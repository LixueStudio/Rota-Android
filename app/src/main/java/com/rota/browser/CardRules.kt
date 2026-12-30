package com.rota.browser

import java.util.Calendar

/** The rules of card numbers; needs no phone. */
object CardRules {
    fun digits(s: String) = s.filter { it in '0'..'9' }

    /** Right length and check digit: catches typing mistakes. */
    fun valid(s: String): Boolean {
        val d = digits(s)
        if (d.length !in 12..19 || d.toSet().size < 2) return false
        var sum = 0
        d.reversed().forEachIndexed { i, c -> val n = c - '0'; sum += if (i % 2 == 0) n else if (n > 4) n * 2 - 9 else n * 2 }
        return sum % 10 == 0
    }

    fun brand(s: String): String {
        val d = digits(s)
        val four = d.take(4).toIntOrNull() ?: 0
        return when {
            d.startsWith("9792") || d.startsWith("65") && d.length >= 4 && four in 6500..6509 -> "troy"
            d.startsWith("4") -> "VISA"
            four / 100 in 51..55 || four in 2221..2720 -> "mastercard"
            four / 100 == 34 || four / 100 == 37 -> "AMEX"
            four / 100 == 50 || four / 100 in 56..58 || four / 100 == 63 || four / 100 == 67 -> "maestro"
            four == 6011 || four / 100 == 65 -> "Discover"
            else -> ""
        }
    }

    /** "4242 4242 4242 4242", American Express in its own rhythm. */
    fun pretty(s: String): String {
        val d = digits(s).take(19)
        return if (brand(d) == "AMEX") listOf(d.take(4), d.drop(4).take(6), d.drop(10)).filter { it.isNotEmpty() }.joinToString(" ") else d.chunked(4).joinToString(" ")
    }

    /** "8/27", "08 / 2027", "0827" -> month and full year. */
    fun expiry(s: String): Pair<Int, Int>? {
        val p = Regex("^\\s*(\\d{1,2})\\s*[/.\\- ]?\\s*(\\d{4}|\\d{2})\\s*$").find(s) ?: return null
        val m = p.groupValues[1].toInt()
        val y = p.groupValues[2].toInt().let { if (it < 100) 2000 + it else it }
        return if (m in 1..12 && y in 2000..2099) m to y else null
    }

    fun expired(m: Int, y: Int, now: Calendar = Calendar.getInstance()) = y * 12 + m < now.get(Calendar.YEAR) * 12 + now.get(Calendar.MONTH) + 1
}

object Waits {
    /** What is left of a wait of [ms] begun at [from] (time since switching on), now being [now]; [same]: not restarted since. */
    fun left(ms: Long, from: Long, same: Boolean, now: Long): Long = (ms - (now - if (same) from else 0L)).coerceIn(0L, ms.coerceAtLeast(0L))
}
