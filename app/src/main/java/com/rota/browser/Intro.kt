package com.rota.browser

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import kotlin.math.min

/**
 * The studio's name when Rota is started from its icon. Android's own start picture shows the same mark at the same
 * place (res/values-v31), so the two run into each other. The home page is made meanwhile; a tap or "back" ends it.
 * Not shown for links from other apps, private windows, or when animations are switched off on the phone.
 */
@SuppressLint("ViewConstructor")
class Intro(private val act: BrowserActivity) : View(act) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val word = WORD.map { path(LETTERS.getValue(it).shape) }
    private val ell = Path().apply { moveTo(23f, 13f); rLineTo(0f, 30f); rLineTo(20f, 0f) }
    private val box = RectF()
    private var glow: Shader? = null
    private val shine = LinearGradient(0f, 0f, 26f, 0f, intArrayOf(0, 0x73ffffff, 0), null, Shader.TileMode.CLAMP)
    private val turn = Matrix()
    private var last = 0L
    private var t = 0f // ms of the film; a slow frame holds it up instead of making it jump
    private var born = 0L
    private var over = false
    private val later = ArrayList<() -> Unit>()

    init {
        isClickable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        ui(LONGEST) { end() }
    }

    /** When the studio's name makes room for Rota. */
    fun then(f: () -> Unit) { if (over) f() else later += f }

    fun end(now: Boolean = false) {
        if (!over) {
            over = true
            act.introOver(this)
            later.toList().forEach { it() }
            later.clear()
            if (!now) return animate().alpha(0f).scaleX(1.07f).scaleY(1.07f).setDuration(280).setInterpolator(EASE).withLayer().withEndAction { drop() }.start()
        }
        if (now) { animate().cancel(); drop() }
    }

    private fun drop() { (parent as? android.view.ViewGroup)?.removeView(this) }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) end()
        return true
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        glow = RadialGradient(0f, 0f, 1f, intArrayOf(0x3dffb82e, 0x14ffb82e, 0), floatArrayOf(0f, .45f, 1f), Shader.TileMode.CLAMP)
    }

    private fun part(from: Float, long: Float) = EASE.getInterpolation(((t - from) / long).coerceIn(0f, 1f))

    override fun onDraw(cv: Canvas) {
        val now = SystemClock.uptimeMillis()
        if (born == 0L) born = now
        if (!over) t += if (last == 0L) 0f else min(now - last, 34L).toFloat()
        last = now
        cv.drawColor(Color.BLACK)
        val d = resources.displayMetrics.density
        val cx = width / 2f
        val cy = height / 2f
        val move = part(110f, 460f)

        // the light behind the mark
        val r = min(width, height) * (.35f + .5f * part(60f, 1000f))
        cv.save()
        cv.translate(cx, cy - 40 * d * move)
        cv.scale(r, r)
        paint.shader = glow
        paint.alpha = (255 * part(60f, 700f)).toInt()
        cv.drawCircle(0f, 0f, 1f, paint)
        cv.restore()
        paint.shader = null
        paint.alpha = 255

        // the mark: first exactly where Android has drawn it (96 dp, in the middle)
        val side = (96 - 18 * move) * d
        cv.save()
        cv.translate(cx - side / 2, cy - side / 2 - 40 * d * move)
        cv.scale(side / 64, side / 64)
        paint.color = AMBER
        box.set(0f, 0f, 64f, 64f)
        cv.drawRoundRect(box, 14f, 14f, paint)
        val sweep = part(420f, 720f)
        if (sweep > 0f && sweep < 1f) {
            turn.setRotate(20f)
            turn.postTranslate(-40f + 120f * sweep, 0f)
            shine.setLocalMatrix(turn)
            paint.shader = shine
            cv.drawRoundRect(box, 14f, 14f, paint)
            paint.shader = null
        }
        paint.color = INK
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 8f
        paint.strokeCap = Paint.Cap.SQUARE
        cv.drawPath(ell, paint)
        paint.style = Paint.Style.FILL
        cv.restore()

        // the name, letter by letter
        val s = min(width * .66f, 290 * d) / LONG
        var x = cx - LONG * s / 2
        val y = cy + 34 * d
        for ((i, c) in WORD.withIndex()) {
            val up = part(300f + i * 36, 420f)
            if (up > 0f) {
                cv.save()
                cv.translate(x, y + 16 * d * (1 - up))
                cv.scale(s, s)
                paint.color = if (i < 5) CREAM else AMBER
                paint.alpha = (255 * up).toInt()
                cv.drawPath(word[i], paint)
                cv.restore()
            }
            x += (LETTERS.getValue(c).wide + GAP) * s
        }

        // a thin line grows from the middle
        val line = part(720f, 480f)
        if (line > 0f) {
            paint.color = AMBER
            paint.alpha = (150 * line).toInt()
            val half = LONG * s * .5f * line
            val ly = y + 700 * s + 18 * d
            cv.drawRect(cx - half, ly, cx + half, ly + 1.5f * d, paint)
        }
        paint.alpha = 255
        if (over) return
        if (t >= FILM || now - born > LONGEST) post { end() } else postInvalidateOnAnimation()
    }

    private class Letter(val wide: Int, val shape: String)

    companion object {
        private const val FILM = 1450f
        private const val LONGEST = 4000L
        private const val AMBER = 0xffffb82e.toInt()
        private const val CREAM = 0xfff6ecd7.toInt()
        private const val INK = 0xff0a0a0a.toInt()
        private const val WORD = "LIXUESTUDIO"
        private const val GAP = 46
        private var shown = false

        /** Once per start of Rota, not each time its window is made again. */
        fun due(): Boolean {
            if (shown || !Prefs.intro || !ValueAnimator.areAnimatorsEnabled()) return false
            shown = true
            return true
        }

        // Barlow Semi Condensed (SIL Open Font License), only the letters of the name: "M x y", "L x y", "Q x y x y", "Z"
        private val LETTERS = mapOf(
        'L' to Letter(493, "M 64 688 L 64 12 Q 64 7 68 4 Q 71 0 76 0 L 168 0 Q 173 0 176 4 Q 180 7 180 12 L 180 595 Q 180 600 185 600 L 460 600 Q 465 600 468 604 Q 472 607 472 612 L 472 688 Q 472 693 468 696 Q 465 700 460 700 L 76 700 Q 71 700 68 696 Q 64 693 64 688 Z"),
        'I' to Letter(243, "M 64 688 L 64 12 Q 64 7 68 4 Q 71 0 76 0 L 168 0 Q 173 0 176 4 Q 180 7 180 12 L 180 688 Q 180 693 176 696 Q 173 700 168 700 L 76 700 Q 71 700 68 696 Q 64 693 64 688 Z"),
        'X' to Letter(538, "M 33 686 L 201 353 Q 202 350 201 347 L 33 14 Q 31 10 31 8 Q 31 0 42 0 L 139 0 Q 149 0 153 9 L 267 242 Q 270 246 273 242 L 386 9 Q 391 0 400 0 L 496 0 Q 503 0 506 4 Q 508 7 505 14 L 337 347 Q 336 350 337 353 L 505 686 Q 507 690 507 692 Q 507 700 496 700 L 400 700 Q 391 700 386 691 L 273 459 Q 270 454 267 459 L 153 691 Q 149 700 139 700 L 42 700 Q 35 700 32 696 Q 30 693 33 686 Z"),
        'U' to Letter(557, "M 58 490 L 58 12 Q 58 7 62 4 Q 65 0 70 0 L 162 0 Q 167 0 170 4 Q 174 7 174 12 L 174 496 Q 174 546 202 577 Q 231 608 278 608 Q 325 608 354 577 Q 383 546 383 496 L 383 12 Q 383 7 386 4 Q 390 0 395 0 L 487 0 Q 492 0 496 4 Q 499 7 499 12 L 499 490 Q 499 555 472 604 Q 444 654 394 681 Q 344 708 278 708 Q 213 708 163 681 Q 113 654 86 604 Q 58 555 58 490 Z"),
        'E' to Letter(513, "M 463 100 L 185 100 Q 180 100 180 105 L 180 293 Q 180 298 185 298 L 363 298 Q 368 298 372 302 Q 375 305 375 310 L 375 386 Q 375 391 372 394 Q 368 398 363 398 L 185 398 Q 180 398 180 403 L 180 595 Q 180 600 185 600 L 463 600 Q 468 600 472 604 Q 475 607 475 612 L 475 688 Q 475 693 472 696 Q 468 700 463 700 L 76 700 Q 71 700 68 696 Q 64 693 64 688 L 64 12 Q 64 7 68 4 Q 71 0 76 0 L 463 0 Q 468 0 472 4 Q 475 7 475 12 L 475 88 Q 475 93 472 96 Q 468 100 463 100 Z"),
        'S' to Letter(513, "M 38 517 L 38 491 Q 38 486 42 482 Q 45 479 50 479 L 140 479 Q 145 479 148 482 Q 152 486 152 491 L 152 511 Q 152 554 182 581 Q 212 608 263 608 Q 310 608 335 584 Q 360 560 360 521 Q 360 494 346 474 Q 332 455 306 438 Q 281 422 228 394 Q 167 362 130 337 Q 93 312 68 273 Q 42 234 42 178 Q 42 92 100 42 Q 157 -8 251 -8 Q 316 -8 366 16 Q 416 41 443 86 Q 470 131 470 189 L 470 210 Q 470 215 466 218 Q 463 222 458 222 L 368 222 Q 363 222 360 218 Q 356 215 356 210 L 356 191 Q 356 148 327 120 Q 298 92 249 92 Q 206 92 181 114 Q 156 137 156 177 Q 156 204 169 223 Q 182 242 208 259 Q 235 276 289 303 Q 361 344 395 367 Q 429 390 452 426 Q 476 463 476 516 Q 476 604 417 656 Q 358 708 259 708 Q 193 708 143 684 Q 93 661 66 618 Q 38 574 38 517 Z"),
        'T' to Letter(516, "M 485 12 L 485 89 Q 485 94 482 98 Q 478 101 473 101 L 318 101 Q 313 101 313 106 L 313 688 Q 313 693 310 696 Q 306 700 301 700 L 209 700 Q 204 700 200 696 Q 197 693 197 688 L 197 106 Q 197 101 192 101 L 43 101 Q 38 101 34 98 Q 31 94 31 89 L 31 12 Q 31 7 34 4 Q 38 0 43 0 L 473 0 Q 478 0 482 4 Q 485 7 485 12 Z"),
        'D' to Letter(545, "M 64 688 L 64 12 Q 64 7 68 4 Q 71 0 76 0 L 283 0 Q 380 0 438 54 Q 497 108 497 198 L 497 502 Q 497 592 438 646 Q 380 700 283 700 L 76 700 Q 71 700 68 696 Q 64 693 64 688 Z M 185 600 L 284 599 Q 327 599 353 570 Q 379 540 381 489 L 381 211 Q 381 160 354 130 Q 328 100 284 100 L 185 100 Q 180 100 180 105 L 180 595 Q 180 600 185 600 Z"),
        'O' to Letter(544, "M 49 491 L 49 209 Q 49 145 76 96 Q 104 46 154 19 Q 205 -8 271 -8 Q 338 -8 388 19 Q 439 46 467 96 Q 495 145 495 209 L 495 491 Q 495 556 467 606 Q 439 655 388 682 Q 338 709 271 709 Q 205 709 154 682 Q 104 655 76 606 Q 49 556 49 491 Z M 379 496 L 379 206 Q 379 155 350 124 Q 320 92 271 92 Q 223 92 194 124 Q 165 155 165 206 L 165 496 Q 165 546 194 578 Q 223 609 271 609 Q 320 609 350 578 Q 379 546 379 496 Z"),
        )
        private val LONG = WORD.sumOf { LETTERS.getValue(it).wide + GAP } - GAP

        private fun path(s: String) = Path().apply {
            val a = s.split(' ')
            var i = 0
            fun n() = a[i++].toFloat()
            while (i < a.size) when (a[i++]) {
                "M" -> moveTo(n(), n())
                "L" -> lineTo(n(), n())
                "Q" -> quadTo(n(), n(), n(), n())
                else -> close()
            }
        }
    }
}
