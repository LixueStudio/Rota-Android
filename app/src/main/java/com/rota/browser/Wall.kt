package com.rota.browser

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.ImageDecoder
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Build
import java.io.File
import java.util.Calendar
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

abstract class Wallpaper : Drawable() {
    override fun setAlpha(a: Int) = Unit
    override fun setColorFilter(f: ColorFilter?) = Unit
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.OPAQUE

    companion object {
        fun of(ctx: Context, id: String = Prefs.wallpaper): Wallpaper = when {
            id == "gokyuzu" -> Sky()
            id == "resim" && Picture.file(ctx).exists() -> Picture(ctx)
            else -> Aurora(id)
        }
    }
}

/**
 * Three soft glows on a dark base (no animation, no battery). Painted once on a small picture that is then
 * stretched: three screen-wide gradients in every frame made menus over the home page stutter.
 */
class Aurora(private val id: String) : Wallpaper() {
    private val p = Paint(Paint.DITHER_FLAG)
    private val w = Theme.wall(id)
    private val stretch = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private var small: Bitmap? = null

    override fun draw(cv: Canvas) {
        if (id == "sade") return cv.drawColor(w.base)
        if (bounds.isEmpty) return
        val b = small ?: Bitmap.createBitmap((bounds.width() / 6).coerceAtLeast(24), (bounds.height() / 6).coerceAtLeast(24), Bitmap.Config.ARGB_8888).also { paint(Canvas(it), Rect(0, 0, it.width, it.height)); small = it }
        cv.drawBitmap(b, null, bounds, stretch)
    }

    override fun onBoundsChange(b: Rect) { small = null }

    private fun paint(cv: Canvas, b: Rect) {
        p.shader = null
        p.color = w.base
        cv.drawRect(b, p)
        val m = max(b.width(), b.height()).toFloat()
        glow(cv, b.left + b.width() * .04f, b.top - .02f * m, m * .62f, w.a, .74f, b)
        glow(cv, b.left + b.width() * 1.04f, b.top + b.height() * .30f, m * .55f, w.b, .60f, b)
        glow(cv, b.left + b.width() * .42f, b.top + b.height() * 1.10f, m * .52f, w.c, .40f, b)
    }

    private fun glow(cv: Canvas, x: Float, y: Float, r: Float, c: Int, a: Float, b: Rect) {
        p.shader = RadialGradient(x, y, r, intArrayOf(Theme.fade(c, a), Theme.fade(c, a * .42f), Theme.fade(c, 0f)), floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP)
        cv.drawRect(b, p)
    }
}

/** Your own picture, filling the screen, a little darker so the texts stay readable. */
class Picture(ctx: Context) : Wallpaper() {
    private val p = Paint(Paint.FILTER_BITMAP_FLAG)
    private val pic: Bitmap? = cached ?: try { BitmapFactory.decodeFile(file(ctx).path) } catch (e: OutOfMemoryError) { null }.also { cached = it }

    override fun draw(cv: Canvas) {
        cv.drawColor(0xff111018.toInt())
        val b = pic ?: return
        val k = max(bounds.width() / b.width.toFloat(), bounds.height() / b.height.toFloat())
        val w = b.width * k
        val h = b.height * k
        val x = bounds.left + (bounds.width() - w) / 2
        val y = bounds.top + (bounds.height() - h) / 2
        cv.save()
        cv.clipRect(bounds)
        cv.drawBitmap(b, null, RectF(x, y, x + w, y + h), p)
        cv.restore()
        p.shader = LinearGradient(0f, bounds.top.toFloat(), 0f, bounds.bottom.toFloat(), 0x55000000, 0x88000000.toInt(), Shader.TileMode.CLAMP)
        cv.drawRect(bounds, p)
        p.shader = null
    }

    companion object {
        private var cached: Bitmap? = null
        fun file(ctx: Context) = File(ctx.filesDir, "wall.jpg")
        fun forget() { cached = null }

        /** Asks for a picture and keeps a copy that is no larger than the screen. */
        fun choose(act: BrowserActivity, done: () -> Unit) {
            val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*")
            val ok = act.forResult(i) { r, d ->
                val u = d?.data
                if (r != android.app.Activity.RESULT_OK || u == null) return@forResult
                io {
                    val m = act.resources.displayMetrics
                    val long = max(m.widthPixels, m.heightPixels)
                    val b = try {
                        if (Build.VERSION.SDK_INT >= 28) ImageDecoder.decodeBitmap(ImageDecoder.createSource(act.contentResolver, u)) { dec, info, _ ->
                            dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                            val s = min(1f, long * 1.1f / min(info.size.width, info.size.height).coerceAtLeast(1))
                            val area = info.size.width.toLong() * info.size.height
                            val k = if (area * s * s > 9_000_000) s * kotlin.math.sqrt(9_000_000.0 / (area * s * s)).toFloat() else s
                            dec.setTargetSize((info.size.width * k).toInt().coerceAtLeast(1), (info.size.height * k).toInt().coerceAtLeast(1))
                        } else {
                            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            act.contentResolver.openInputStream(u).use { BitmapFactory.decodeStream(it, null, o) }
                            var n = 1
                            while (min(o.outWidth, o.outHeight) / (n * 2) >= m.widthPixels) n *= 2
                            act.contentResolver.openInputStream(u).use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = n }) }
                        }
                    } catch (e: Exception) {
                        android.util.Log.w("Rota", "picture", e)
                        null
                    }
                    if (b == null) return@io ui { act.toast(t("Bu resim açılamadı")) }
                    file(act).outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 88, it) }
                    cached = null
                    ui { done() }
                }
            }
            if (!ok) act.toast(t("Dosya seçici açılamadı"))
        }
    }
}

/**
 * Live sky (newtab.js on the desktop): colours follow the time of day, the sun or the moon stands where it
 * should, stars come out at night, clouds and grey light follow the weather when a city is set.
 * Redrawn once a minute, so it costs next to nothing.
 */
class Sky(private val at: Calendar? = null) : Wallpaper() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)

    private class Step(val h: Float, val top: Int, val mid: Int, val glow: Int, val low: Int)

    private val steps = listOf(
        Step(-1f, 0xff020617.toInt(), 0xff0b1030.toInt(), 0xff1e1b4b.toInt(), 0xff020208.toInt()),
        Step(-.25f, 0xff0b1238.toInt(), 0xff1e2a6b.toInt(), 0xff4338ca.toInt(), 0xff05060f.toInt()),
        Step(-.06f, 0xff1e2a6b.toInt(), 0xff6d4c9a.toInt(), 0xfff97316.toInt(), 0xff1a0d12.toInt()),
        Step(.06f, 0xff3b5bb5.toInt(), 0xfff08a5d.toInt(), 0xfffbbf24.toInt(), 0xff2a1410.toInt()),
        Step(.3f, 0xff1d4ed8.toInt(), 0xff3b82f6.toInt(), 0xff7dd3fc.toInt(), 0xff0b2447.toInt()),
        Step(1f, 0xff1e40af.toInt(), 0xff2563eb.toInt(), 0xff93c5fd.toInt(), 0xff0c2a5a.toInt()),
    )

    override fun draw(cv: Canvas) {
        val b = bounds
        val now = at ?: Calendar.getInstance()
        val hour = now.get(Calendar.HOUR_OF_DAY) + now.get(Calendar.MINUTE) / 60.0
        val w = Weather.last
        // Sunrise and sunset: the city's own, or an estimate for Türkiye from the day of the year.
        val c = cos(2 * PI * (now.get(Calendar.DAY_OF_YEAR) - 172) / 365)
        val rise = w?.sunrise ?: (6.6 - 1.15 * c)
        val set = w?.sunset ?: (18.5 + 1.8 * c)
        val day = hour in rise..set
        val h = (if (day) sin(PI * (hour - rise) / (set - rise)) else -sin(PI * ((hour - set + 24) % 24) / (24 - (set - rise)))).toFloat()
        var i = 0
        while (i < steps.size - 2 && h > steps[i + 1].h) i++
        val (s, e) = steps[i] to steps[i + 1]
        val k = ((h - s.h) / (e.h - s.h)).coerceIn(0f, 1f)
        val kind = Weather.kind(w?.code)
        val wide = b.width().toFloat()
        val high = b.height().toFloat()
        cv.save()
        cv.clipRect(b)
        cv.translate(b.left.toFloat(), b.top.toFloat())

        p.shader = LinearGradient(0f, 0f, 0f, high, intArrayOf(Theme.mix(s.top, e.top, k), Theme.mix(s.mid, e.mid, k), Theme.mix(s.low, e.low, k)), floatArrayOf(0f, .58f, 1f), Shader.TileMode.CLAMP)
        cv.drawRect(0f, 0f, wide, high, p)

        val way = (if (day) (hour - rise) / (set - rise) else ((hour - set + 24) % 24) / (24 - (set - rise))).toFloat()
        val x = wide * (.08f + way * .84f)
        val y = high * (.70f - sin(PI * way).toFloat() * .58f)
        val m = max(wide, high)
        disc(cv, x, y, m * .5f, intArrayOf(Theme.fade(Theme.mix(s.glow, e.glow, k), .62f), Theme.fade(Theme.mix(s.glow, e.glow, k), 0f)), floatArrayOf(0f, 1f))

        val clear = kind == "clear" || kind == "cloudy"
        val night = (-h * 3).coerceIn(0f, 1f)
        if (night > 0f && clear) {
            val r = Random(7)
            repeat(150) {
                p.color = Theme.fade(Color.WHITE, night * (.35f + r.nextFloat() * .6f))
                cv.drawCircle(r.nextFloat() * wide, r.nextFloat() * high * .72f, wide * (if (r.nextFloat() < .15f) .0026f else .0014f), p)
            }
        }
        val size = min(wide, high)
        val veil = if (clear) 1f else .3f
        if (day) disc(cv, x, y, size * .15f, intArrayOf(Theme.fade(0xfffffbe8.toInt(), veil), Theme.fade(0xfffffbe8.toInt(), veil), Theme.fade(0xfffde68a.toInt(), .8f * veil), Theme.fade(0xfffdba74.toInt(), 0f)), floatArrayOf(0f, .44f, .54f, 1f))
        else moon(cv, x, y, size * .062f, now.timeInMillis, veil)

        val cloud = if (kind == "clear") (h * 2.5f).coerceIn(0f, 1f) * .34f else .5f
        if (cloud > 0f) for ((cx, cy, cw) in listOf(Triple(.16f, .14f, .95f), Triple(.86f, .24f, .75f), Triple(.5f, .07f, if (kind == "clear") 0f else 1.2f))) if (cw > 0f) {
            cv.save()
            cv.translate(wide * cx, high * cy)
            cv.scale(1f, .28f)
            disc(cv, 0f, 0f, size * .5f * cw, intArrayOf(Theme.fade(Color.WHITE, cloud), Theme.fade(Color.WHITE, cloud * .5f), Theme.fade(Color.WHITE, 0f)), floatArrayOf(0f, .55f, 1f))
            cv.restore()
        }
        val grey = when (kind) { "overcast", "rain", "snow" -> 0x73788088; "storm" -> 0x99323642.toInt(); "fog" -> 0x80b4bac2.toInt(); else -> 0 }
        if (grey != 0) cv.drawColor(grey)
        if (kind == "rain" || kind == "storm" || kind == "snow") {
            val r = Random(31)
            val snow = kind == "snow"
            repeat(if (snow) 130 else 170) {
                val dx = r.nextFloat() * wide
                val dy = r.nextFloat() * high
                p.color = Theme.fade(if (snow) Color.WHITE else 0xffcddeff.toInt(), .18f + r.nextFloat() * .4f)
                p.strokeWidth = wide * .0022f
                if (snow) cv.drawCircle(dx, dy, wide * (.0022f + r.nextFloat() * .003f), p) else cv.drawLine(dx, dy, dx - wide * .008f, dy + high * .022f, p)
            }
        }
        // Texts are white: the day sky gets a light shade behind them.
        p.shader = LinearGradient(0f, 0f, 0f, high, 0x22000000, 0x55000000, Shader.TileMode.CLAMP)
        cv.drawRect(0f, 0f, wide, high, p)
        p.shader = null
        cv.restore()
    }

    private fun disc(cv: Canvas, x: Float, y: Float, r: Float, c: IntArray, at: FloatArray) {
        p.shader = RadialGradient(x, y, r, c, at, Shader.TileMode.CLAMP)
        cv.drawCircle(x, y, r, p)
        p.shader = null
    }

    private fun moon(cv: Canvas, x: Float, y: Float, r: Float, time: Long, veil: Float) {
        val age = ((time - 947182440000L) / 86400000.0 / 29.530588853).mod(1.0) // 0 = new, 0.5 = full
        val lit = 1 - abs(age - .5) * 2
        if (lit < .06) return
        disc(cv, x, y, r * 2.6f, intArrayOf(Theme.fade(0xfff1f0ea.toInt(), .28f * veil), Theme.fade(0xfff1f0ea.toInt(), 0f)), floatArrayOf(0f, 1f))
        val shape = Path().apply { addCircle(x, y, r, Path.Direction.CW) }
        if (lit < .97) shape.op(Path().apply { addCircle(x + (if (age < .5) -1 else 1) * r * 2 * lit.toFloat(), y, r, Path.Direction.CW) }, Path.Op.DIFFERENCE)
        p.color = Theme.fade(0xfff1f0ea.toInt(), veil)
        cv.drawPath(shape, p)
    }
}

/** Weather for the new tab (Open-Meteo, no key). Only the city name you typed is sent. */
object Weather {
    class Now(val city: String, val code: Int, val temp: Int, val max: Int, val min: Int, val sunrise: Double?, val sunset: Double?)

    var last: Now? = null
        private set
    private var asked = ""
    private var at = 0L

    fun kind(code: Int?) = when (code) {
        null, 0, 1 -> "clear"
        2 -> "cloudy"
        3 -> "overcast"
        45, 48 -> "fog"
        in 51..67, in 80..82 -> "rain"
        in 71..77, 85, 86 -> "snow"
        else -> if (code >= 95) "storm" else "clear"
    }

    fun words(code: Int): Pair<String, String> = when (code) {
        0 -> "☀️" to "Açık"
        1 -> "🌤️" to "Az bulutlu"
        2 -> "⛅" to "Parçalı bulutlu"
        3 -> "☁️" to "Kapalı"
        45, 48 -> "🌫️" to "Sisli"
        in 51..57 -> "🌦️" to "Çisenti"
        in 61..67 -> "🌧️" to "Yağmurlu"
        in 71..77 -> "🌨️" to "Karlı"
        in 80..82 -> "🌧️" to "Sağanak"
        85, 86 -> "❄️" to "Kar sağanağı"
        else -> if (code >= 95) "⛈️" to "Fırtına" else "🌡️" to ""
    }

    private fun hour(iso: String): Double? = Regex("T(\\d\\d):(\\d\\d)").find(iso)?.groupValues?.let { it[1].toInt() + it[2].toInt() / 60.0 }

    @SuppressLint("SimpleDateFormat")
    fun load(done: () -> Unit) {
        val city = Prefs.weatherCity.trim()
        if (city.isEmpty()) { last = null; return }
        if (city == asked && System.currentTimeMillis() - at < 30 * 60000) return
        asked = city
        at = System.currentTimeMillis()
        io {
            val n = try {
                val g = org.json.JSONObject(Web.get("https://geocoding-api.open-meteo.com/v1/search?count=1&language=${Tr.locale.language}&name=${Urls.enc(city)}")).getJSONArray("results").getJSONObject(0)
                val f = org.json.JSONObject(Web.get("https://api.open-meteo.com/v1/forecast?latitude=${g.getDouble("latitude")}&longitude=${g.getDouble("longitude")}&current=temperature_2m,weather_code&daily=temperature_2m_max,temperature_2m_min,sunrise,sunset&forecast_days=1&timezone=auto"))
                val c = f.getJSONObject("current")
                val d = f.getJSONObject("daily")
                fun day(k: String) = Math.round(d.getJSONArray(k).getDouble(0)).toInt()
                Now(g.getString("name"), c.getInt("weather_code"), Math.round(c.getDouble("temperature_2m")).toInt(), day("temperature_2m_max"), day("temperature_2m_min"), hour(d.getJSONArray("sunrise").getString(0)), hour(d.getJSONArray("sunset").getString(0)))
            } catch (e: Exception) {
                android.util.Log.i("Rota", "weather: $e")
                null
            }
            ui {
                if (n == null) at = System.currentTimeMillis() - 25 * 60000 // try again in five minutes
                if (n != null || last?.city != null) last = n ?: last
                done()
            }
        }
    }

    fun forget() { asked = ""; last = null }
}

/** Exchange rates (open.er-api.com, like the desktop), kept for 12 hours. */
object Rates {
    private var rates: Map<String, Double>? = null

    /** What is known right now; asks for new rates in the background when they are old. */
    fun now(then: (() -> Unit)? = null): Map<String, Double>? {
        if (rates == null) rates = Prefs.rates.takeIf { it.isNotEmpty() }?.let { read(it) }
        if (System.currentTimeMillis() - Prefs.number("n:rates") > 12 * 3600000L && !busy) {
            busy = true
            io {
                try {
                    val s = Web.get("https://open.er-api.com/v6/latest/USD")
                    val r = read(s)
                    if (r != null) {
                        Prefs.rates = org.json.JSONObject().put("rates", org.json.JSONObject(r)).toString()
                        Prefs.setNumber("n:rates", System.currentTimeMillis())
                        ui { rates = r; then?.invoke() }
                    }
                } finally {
                    busy = false
                }
            }
        }
        return rates
    }

    @Volatile private var busy = false
    private fun read(s: String): Map<String, Double>? = try {
        val o = org.json.JSONObject(s).getJSONObject("rates")
        o.keys().asSequence().associateWith { o.getDouble(it) }.takeIf { it.containsKey("TRY") }
    } catch (e: org.json.JSONException) {
        null
    }
}

object Web {
    /** Small text from the web, for Rota's own services. */
    fun get(url: String, headers: Map<String, String> = emptyMap()): String {
        val c = Route.open(url)
        c.connectTimeout = 6000
        c.readTimeout = 6000
        headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
        try {
            if (c.responseCode != 200) throw java.io.IOException("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }
}
