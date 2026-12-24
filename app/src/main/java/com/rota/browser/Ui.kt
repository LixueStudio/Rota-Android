package com.rota.browser

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

class Skin(val id: String, val name: String, val accent: Int, val accent2: Int, val dark: IntArray, val light: IntArray)

/** Colours of the running window; the themes are the desktop's (src/main/skins.js). */
object Theme {
    private fun c(s: String) = Color.parseColor("#$s")
    private fun tones(vararg s: String) = IntArray(4) { c(s[it]) } // bg, bar, card, field

    val SKINS = listOf(
        Skin("mor", "Gece Moru", c("8b5cf6"), c("ec4899"), tones("13121c", "1e1d2a", "282738", "16151f"), tones("ebe9f3", "f9f8fd", "ffffff", "efedf6")),
        Skin("okyanus", "Okyanus", c("0ea5e9"), c("6366f1"), tones("0d1520", "15202e", "1d2b3d", "101a26"), tones("e6eef6", "f6f9fd", "ffffff", "e9f0f7")),
        Skin("orman", "Orman", c("22c55e"), c("14b8a6"), tones("0f1712", "17221b", "203026", "121b15"), tones("e8f0ea", "f7fbf8", "ffffff", "ebf2ed")),
        Skin("gunbatimi", "Gün Batımı", c("f97316"), c("e11d48"), tones("1a1210", "251a17", "322320", "1d1412"), tones("f5ebe6", "fdf8f6", "ffffff", "f6eee9")),
        Skin("gul", "Gül", c("ec4899"), c("f43f5e"), tones("1a1117", "251922", "33212e", "1d1319"), tones("f6e9f0", "fdf7fa", "ffffff", "f7edf2")),
        Skin("grafit", "Grafit", c("a1a1aa"), c("e4e4e7"), tones("111113", "1b1b1e", "26262a", "141416"), tones("ebebee", "fafafa", "ffffff", "efeff2")),
    )

    /** Theme made from one colour, mixed the way the desktop does for "Sistem rengi". */
    private fun made(id: String, name: String, a: Int): Skin {
        fun m(base: String, t: Float) = mix(c(base), a, t)
        return Skin(id, name, a, turn(a, 40f), intArrayOf(m("121216", .05f), m("1c1c21", .07f), m("27272d", .09f), m("151519", .05f)), intArrayOf(m("ececf0", .06f), m("fafafc", .03f), Color.WHITE, m("efeff3", .05f)))
    }

    /** The phone's own accent colour (Android 12 and later take it from the wallpaper). */
    private fun phoneColour(ctx: Context) = if (android.os.Build.VERSION.SDK_INT >= 31) ctx.getColor(android.R.color.system_accent1_500) else c("8b5cf6")

    fun skins(ctx: Context) = SKINS + made("sistem", "Sistem rengi", phoneColour(ctx)) + made("kendi", "Kendi rengin", Prefs.ownColour)

    // Wallpapers of the new tab: three glows and a base (src/pages/newtab.css).
    class Wall(val name: String, val a: Int, val b: Int, val c: Int, val base: Int)

    private val WALLS = linkedMapOf(
        "aurora" to Wall("Aurora", c("7c3aed"), c("db2777"), c("f59e0b"), c("0b0a12")),
        "okyanus" to Wall("Okyanus", c("0ea5e9"), c("6366f1"), c("14b8a6"), c("050b14")),
        "orman" to Wall("Orman", c("16a34a"), c("0d9488"), c("84cc16"), c("060d09")),
        "gunbatimi" to Wall("Gün Batımı", c("f97316"), c("e11d48"), c("facc15"), c("120705")),
        "gece" to Wall("Gece", c("312e81"), c("1e1b4b"), c("4338ca"), c("020617")),
        "sade" to Wall("Sade", c("111018"), c("111018"), c("111018"), c("111018")),
    )
    val WALL_NAMES = linkedMapOf("tema" to "Temaya uy") + WALLS.mapValues { it.value.name } + mapOf("gokyuzu" to "Canlı gökyüzü", "resim" to "Kendi resmin")

    fun wall(id: String): Wall = WALLS[id] ?: when (skin.id) {
        "mor" -> WALLS["aurora"]!!
        "okyanus", "orman", "gunbatimi" -> WALLS[skin.id]!!
        "gul" -> Wall("", c("ec4899"), c("e11d48"), c("a855f7"), c("140710"))
        "grafit" -> Wall("", c("52525b"), c("3f3f46"), c("71717a"), c("0b0b0c"))
        else -> Wall("", mix(skin.accent, Color.BLACK, .12f), turn(skin.accent, 40f), turn(skin.accent, -50f), mix(c("08080c"), skin.accent, .05f))
    }

    var skin = SKINS[0]
        private set
    var dark = true
    var accent = 0
    var accent2 = 0

    /** The accent for text and icons: moved towards white or black until it can be read on the window. */
    var ink = 0
    var bg = 0
    var bar = 0
    var card = 0
    var field = 0
    var text = 0
    var muted = 0
    var line = 0
    var ripple = 0
    var onAccent = Color.WHITE
    val warn get() = if (dark) 0xfffbbf24.toInt() else 0xffb45309.toInt()
    val danger get() = if (dark) 0xfff87171.toInt() else 0xffb91c1c.toInt()

    fun load(ctx: Context, private: Boolean) {
        val night = ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        dark = private || when (Prefs.theme) { "dark" -> true; "light" -> false; else -> night }
        skin = skins(ctx).firstOrNull { it.id == Prefs.skin } ?: SKINS[0]
        val tones = when {
            private -> intArrayOf(c("0d0b14"), c("191327"), c("251c3a"), c("110d1b"))
            !dark -> skin.light
            Prefs.trueBlack -> intArrayOf(Color.BLACK, mix(Color.BLACK, skin.dark[1], .45f), mix(Color.BLACK, skin.dark[2], .75f), mix(Color.BLACK, skin.dark[1], .8f))
            else -> skin.dark
        }
        accent = if (private) c("a78bfa") else skin.accent
        // The grey theme's light accent would vanish on white.
        if (!dark && skin.id == "grafit") accent = c("52525b")
        accent2 = if (private) c("7c3aed") else skin.accent2
        bg = tones[0]
        bar = tones[1]
        card = tones[2]
        field = tones[3]
        text = if (dark) c("f3f2f8") else c("1c1a26")
        muted = if (dark) c("a3a0b5") else c("5f5b6f")
        line = if (dark) 0x1fffffff else 0x1a000000
        ripple = if (dark) 0x2effffff else 0x22000000
        onAccent = if (contrast(Color.WHITE, accent) >= 3.5) Color.WHITE else c("17151f")
        ink = readable(accent, if (dark) card else bg)
    }

    // ---- colour arithmetic
    fun fade(c: Int, a: Float) = Color.argb((255 * a).toInt(), Color.red(c), Color.green(c), Color.blue(c))

    fun mix(a: Int, b: Int, t: Float): Int {
        fun ch(x: Int, y: Int) = Math.round(x + (y - x) * t)
        return Color.rgb(ch(Color.red(a), Color.red(b)), ch(Color.green(a), Color.green(b)), ch(Color.blue(a), Color.blue(b)))
    }

    /** The same colour further around the colour wheel. */
    private fun turn(c: Int, deg: Float): Int {
        val h = FloatArray(3)
        Color.colorToHSV(c, h)
        h[0] = (h[0] + deg + 360) % 360
        return Color.HSVToColor(h)
    }

    fun contrast(a: Int, b: Int): Double {
        val x = Color.luminance(a) + .05
        val y = Color.luminance(b) + .05
        return if (x > y) x / y else y / x
    }

    fun readable(c: Int, on: Int, min: Double = 4.5): Int {
        val to = if (Color.luminance(on) < .2f) Color.WHITE else Color.BLACK
        for (i in 0..20) mix(c, to, i / 20f).let { if (contrast(it, on) >= min) return it }
        return to
    }
}

val EASE = PathInterpolator(.2f, .8f, .2f, 1f)

fun Context.dp(v: Number): Int = Math.round(v.toFloat() * resources.displayMetrics.density)
fun View.dp(v: Number): Int = context.dp(v)

fun rounded(color: Int, r: Float, stroke: Int = 0, strokeW: Int = 0) = GradientDrawable().apply {
    setColor(color)
    cornerRadius = r
    if (strokeW > 0) setStroke(strokeW, stroke)
}

fun Context.pressable(color: Int = Color.TRANSPARENT, radius: Number = 12): RippleDrawable {
    val r = dp(radius).toFloat()
    return RippleDrawable(ColorStateList.valueOf(Theme.ripple), if (color == Color.TRANSPARENT) null else rounded(color, r), rounded(Color.WHITE, r))
}

fun iconRes(ctx: Context, name: String) = when (name) {
    "back" -> R.drawable.ic_back; "forward" -> R.drawable.ic_forward; "reload" -> R.drawable.ic_reload; "close" -> R.drawable.ic_close
    "home" -> R.drawable.ic_home; "plus" -> R.drawable.ic_plus; "menu" -> R.drawable.ic_menu; "star" -> R.drawable.ic_star
    "star_full" -> R.drawable.ic_star_full; "shield" -> R.drawable.ic_shield; "download" -> R.drawable.ic_download; "lock" -> R.drawable.ic_lock
    "warn" -> R.drawable.ic_warn; "search" -> R.drawable.ic_search; "globe" -> R.drawable.ic_globe; "history" -> R.drawable.ic_history
    "book" -> R.drawable.ic_book; "reader" -> R.drawable.ic_reader; "moon" -> R.drawable.ic_moon; "settings" -> R.drawable.ic_settings
    "volume" -> R.drawable.ic_volume; "up" -> R.drawable.ic_up; "down" -> R.drawable.ic_down; "folder" -> R.drawable.ic_folder
    "incognito" -> R.drawable.ic_incognito; "trash" -> R.drawable.ic_trash; "edit" -> R.drawable.ic_edit; "copy" -> R.drawable.ic_copy
    "gemini" -> R.drawable.ic_gemini; "more" -> R.drawable.ic_more; "share" -> R.drawable.ic_share; "find" -> R.drawable.ic_find
    "desktop" -> R.drawable.ic_desktop; "textsize" -> R.drawable.ic_textsize; "translate" -> R.drawable.ic_translate; "print" -> R.drawable.ic_print
    "mic" -> R.drawable.ic_mic; "check" -> R.drawable.ic_check; "external" -> R.drawable.ic_external; "fill" -> R.drawable.ic_fill
    "pause" -> R.drawable.ic_pause; "play" -> R.drawable.ic_play; "camera" -> R.drawable.ic_camera; "place" -> R.drawable.ic_place
    "brush" -> R.drawable.ic_brush; "info" -> R.drawable.ic_info; "key" -> R.drawable.ic_key; "note" -> R.drawable.ic_note
    "qr" -> R.drawable.ic_qr; "clock" -> R.drawable.ic_clock; "wand" -> R.drawable.ic_wand; "child" -> R.drawable.ic_child
    "eye" -> R.drawable.ic_eye; "marker" -> R.drawable.ic_marker; "layers" -> R.drawable.ic_layers; "tools" -> R.drawable.ic_tools; "cloud" -> R.drawable.ic_cloud; "bell" -> R.drawable.ic_bell
    "vpn" -> R.drawable.ic_vpn; "power" -> R.drawable.ic_power; "card" -> R.drawable.ic_card; "person" -> R.drawable.ic_person
    "route" -> R.drawable.ic_route; "focus" -> R.drawable.ic_focus; "speed" -> R.drawable.ic_speed
    else -> R.drawable.ic_sparkle
}

/** A site's own icon. Black ones (GitHub) get a light plate on dark themes, or they can't be seen. */
fun ImageView.site(b: android.graphics.Bitmap) {
    imageTintList = null
    setImageBitmap(b)
    if (!Theme.dark) return
    val s = android.graphics.Bitmap.createScaledBitmap(b, 8, 8, true)
    var light = 0
    var n = 0
    for (y in 0..7) for (x in 0..7) s.getPixel(x, y).let { c -> if (Color.alpha(c) > 90) { n++; light += (Color.red(c) * 3 + Color.green(c) * 6 + Color.blue(c)) / 10 } }
    if (n > 0 && light / n < 60) {
        val p = context.dp(2)
        setPadding(p, p, p, p)
        background = rounded(0xffe8e6ef.toInt(), context.dp(6).toFloat())
    }
}

fun ImageView.icon(name: String, color: Int = Theme.text) {
    setImageResource(iconRes(context, name))
    imageTintList = ColorStateList.valueOf(color)
}

fun Context.iconView(name: String, color: Int = Theme.text, pad: Number = 0) = ImageView(this).apply {
    icon(name, color)
    scaleType = ImageView.ScaleType.FIT_CENTER
    dp(pad).let { setPadding(it, it, it, it) }
}

/** The colours of the little plates behind icons: related things share one. */
private val PLATES = listOf(
    intArrayOf(0xff8b5cf6.toInt(), 0xff6d28d9.toInt()) to setOf("brush", "sparkle", "gemini", "wand", "incognito", "layers", "key"),
    intArrayOf(0xff3b82f6.toInt(), 0xff4338ca.toInt()) to setOf("search", "globe", "find", "desktop", "home", "route", "translate", "qr", "external"),
    intArrayOf(0xff10b981.toInt(), 0xff0f766e.toInt()) to setOf("shield", "vpn", "lock", "check", "download", "card", "speed"),
    intArrayOf(0xfff97316.toInt(), 0xffc2410c.toInt()) to setOf("star", "star_full", "history", "clock", "bell", "warn", "reload"),
    intArrayOf(0xffec4899.toInt(), 0xffbe185d.toInt()) to setOf("child", "play", "camera", "person", "note", "focus", "volume"),
    intArrayOf(0xff0ea5e9.toInt(), 0xff0369a1.toInt()) to setOf("cloud", "reader", "book", "moon", "textsize", "place", "print"),
)

fun plateColours(icon: String): IntArray = if (Theme.skin.id == "grafit") intArrayOf(0xff71717a.toInt(), 0xff3f3f46.toInt()) else PLATES.firstOrNull { icon in it.second }?.first ?: intArrayOf(0xff64748b.toInt(), 0xff475569.toInt())

fun gradient(colours: IntArray, r: Float) = GradientDrawable(GradientDrawable.Orientation.TL_BR, colours).apply { cornerRadius = r }

/** See-through glass with a thin edge that runs through the theme's colours. */
class Rim(private val r: Float, private val line: Float, private val fill: Int) : android.graphics.drawable.Drawable() {
    private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)

    override fun draw(c: android.graphics.Canvas) {
        val b = android.graphics.RectF(bounds)
        p.style = android.graphics.Paint.Style.FILL
        p.shader = null
        p.color = fill
        c.drawRoundRect(b, r, r, p)
        b.inset(line / 2, line / 2)
        p.style = android.graphics.Paint.Style.STROKE
        p.strokeWidth = line
        p.color = Color.WHITE
        p.shader = android.graphics.LinearGradient(b.left, b.top, b.right, b.bottom, intArrayOf(0xb3ffffff.toInt(), Theme.fade(Theme.skin.accent, .9f), Theme.fade(Theme.skin.accent2, .9f), 0x59ffffff), null, android.graphics.Shader.TileMode.CLAMP)
        c.drawRoundRect(b, r, r, p)
    }

    override fun setAlpha(a: Int) = Unit
    override fun setColorFilter(f: android.graphics.ColorFilter?) = Unit
    @Deprecated("Android asks for it") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
}

/** White icon on a coloured plate. */
fun Context.plate(name: String, pad: Number = 8.5f, radius: Number = 11) = iconView(name, Color.WHITE, pad).apply { background = gradient(plateColours(name), dp(radius).toFloat()) }

/** Icon button with a round press effect and a spoken name. */
fun Context.iconButton(name: String, label: String, color: Int = Theme.text, pad: Number = 11, onTap: () -> Unit) = iconView(name, color, pad).apply {
    background = pressable(radius = 30)
    contentDescription = t(label)
    if (android.os.Build.VERSION.SDK_INT >= 26) tooltipText = t(label)
    setOnClickListener { onTap() }
}

fun Context.label(s: CharSequence, sp: Number = 15, color: Int = Theme.text, bold: Boolean = false, lines: Int = 0) = TextView(this).apply {
    text = s
    textSize = sp.toFloat()
    setTextColor(color)
    if (bold) typeface = MEDIUM
    if (lines > 0) {
        maxLines = lines
        ellipsize = TextUtils.TruncateAt.END
    }
}

val MEDIUM: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
val THIN: Typeface = Typeface.create("sans-serif-thin", Typeface.NORMAL)

fun Context.button(s: String, primary: Boolean = true, onTap: () -> Unit) = label(t(s), 15, if (primary) Theme.onAccent else Theme.text, true).apply {
    gravity = Gravity.CENTER
    minHeight = dp(46)
    setPadding(dp(20), 0, dp(20), 0)
    background = pressable(if (primary) Theme.accent else Theme.line, 23)
    setOnClickListener { onTap() }
}

fun Context.input(hint: String, value: String = "") = EditText(this).apply {
    this.hint = t(hint)
    setText(value)
    textSize = 16f
    setTextColor(Theme.text)
    setHintTextColor(Theme.muted)
    background = rounded(Theme.field, dp(14).toFloat(), Theme.line, dp(1))
    setPadding(dp(14), dp(12), dp(14), dp(12))
    isSingleLine = true
}

fun column(ctx: Context, f: LinearLayout.() -> Unit = {}) = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; f() }
fun row(ctx: Context, f: LinearLayout.() -> Unit = {}) = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; f() }

fun lp(w: Int, h: Int, weight: Float = 0f, l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0) =
    LinearLayout.LayoutParams(w, h, weight).apply { setMargins(l, t, r, b) }

fun flp(w: Int, h: Int, gravity: Int = Gravity.NO_GRAVITY) = FrameLayout.LayoutParams(w, h, gravity)

fun View.showKeyboard() = post {
    requestFocus()
    (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(this, 0)
}

fun View.hideKeyboard() {
    (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(windowToken, 0)
}

/** A long press gives the usual short buzz. */
fun View.onHold(f: () -> Unit) = setOnLongClickListener {
    f()
    true
}

/** Thin load bar with the theme's two colours. */
class LoadBar(ctx: Context) : View(ctx) {
    private val p = Paint()
    private var shown = 0f
    private var anim: android.animation.ValueAnimator? = null

    init {
        alpha = 0f
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        p.shader = LinearGradient(0f, 0f, w.toFloat(), 0f, Theme.accent, Theme.accent2, Shader.TileMode.CLAMP)
    }

    override fun onDraw(c: Canvas) = c.drawRect(0f, 0f, width * shown, height.toFloat(), p)

    fun set(progress: Int, instant: Boolean = false) {
        anim?.cancel()
        val to = progress / 100f
        if (instant || to < shown) {
            shown = if (instant) to else 0f
            invalidate()
        }
        val on = progress in 1..99
        animate().cancel()
        if (instant) alpha = if (on) 1f else 0f else animate().alpha(if (on) 1f else 0f).setStartDelay(if (on) 0 else 180).setDuration(180).start()
        if (instant) return
        anim = android.animation.ValueAnimator.ofFloat(shown, to).apply {
            duration = 260
            interpolator = DecelerateInterpolator()
            addUpdateListener { shown = it.animatedValue as Float; this@LoadBar.invalidate() }
            start()
        }
    }
}
