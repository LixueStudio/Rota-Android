package com.rota.browser

import java.text.NumberFormat
import java.util.Locale

/**
 * Address bar converters, ported from the desktop's src/main/convert.js: "100 usd to try", "100 dolar kaç tl",
 * "50 km to mil", "30 c to f", "rgb(255,0,0) to hex". Only currency needs rates, and those are passed in.
 */
object Convert {
    class Answer(val title: String, val value: String)

    private val CUR = HashMap<String, String>().apply {
        for (l in listOf("USD usd dolar $", "EUR eur euro avro €", "GBP gbp sterlin £", "TRY try tl lira ₺", "JPY jpy yen", "CHF chf frank", "RUB rub ruble", "CNY cny yuan", "AED aed", "SAR sar riyal", "CAD cad", "AUD aud", "AZN azn manat"))
            l.split(' ').let { w -> w.drop(1).forEach { put(it, w[0]) } }
    }

    private val UNITS = HashMap<String, Pair<String, Double>>().apply {
        fun add(group: String, vararg u: Pair<String, Double>) = u.forEach { (names, f) -> names.split(' ').forEach { put(it, group to f) } }
        add("len", "mm" to .001, "cm" to .01, "m metre" to 1.0, "km" to 1000.0, "in inç inch" to .0254, "ft feet foot" to .3048, "yd" to .9144, "mi mil mile" to 1609.344)
        add("mass", "mg" to .000001, "g gr" to .001, "kg" to 1.0, "ton" to 1000.0, "lb lbs pound" to .45359237, "oz ons" to .028349523125)
        add("vol", "ml" to .001, "l lt litre" to 1.0, "gal galon" to 3.785411784)
        add("speed", "kmh km/h km/s" to 1.0, "mph" to 1.609344, "m/s" to 3.6)
        add("data", "b" to 1.0, "kb" to 1024.0, "mb" to 1048576.0, "gb" to 1073741824.0, "tb" to 1099511627776.0)
    }

    private val TEMP = mapOf("c" to 'C', "°c" to 'C', "celsius" to 'C', "santigrat" to 'C', "f" to 'F', "°f" to 'F', "fahrenheit" to 'F', "k" to 'K', "kelvin" to 'K')
    private val TR = Locale("tr", "TR")

    private fun fmt(v: Double, max: Int = 4) = NumberFormat.getNumberInstance(TR).apply { maximumFractionDigits = max }.format(v)
    private fun num(s: String) = s.replace(Regex("\\s"), "").replace(Regex("\\.(?=\\d{3}(\\D|$))"), "").replace(',', '.').toDoubleOrNull()

    private fun colour(q: String): Answer? {
        Regex("^rgba?\\(\\s*(\\d{1,3})\\s*,\\s*(\\d{1,3})\\s*,\\s*(\\d{1,3})\\s*(?:,\\s*[\\d.]+\\s*)?\\)(?:\\s*(?:to|=|->)?\\s*hex)?$").find(q)?.let { m ->
            val hex = "#" + (1..3).joinToString("") { "%02x".format(minOf(255, m.groupValues[it].toInt())) }
            return Answer("$q = $hex", hex)
        }
        val m = Regex("^#?([0-9a-f]{6}|[0-9a-f]{3})\\s*(?:to|=|->)\\s*rgb$").find(q) ?: Regex("^#([0-9a-f]{6}|[0-9a-f]{3})$").find(q) ?: return null
        val h = m.groupValues[1].let { if (it.length == 3) it.map { c -> "$c$c" }.joinToString("") else it }
        val n = h.toInt(16)
        val rgb = "rgb(${n shr 16 and 255}, ${n shr 8 and 255}, ${n and 255})"
        return Answer("#$h = $rgb", rgb)
    }

    private val ASK = Regex("^([\\d.,\\s]*\\d)\\s*([^\\d\\s?]+)(?:\\s+(?:(?:to|in|=|->|ka[çc]|ne kadar)\\s+)?([^\\d\\s?]+))?\\s*(?:ka[çc]|eder|ediyor|\\?|\\s)*$")

    /** True when an answer would need exchange rates. */
    fun money(text: String) = ASK.find(text.trim().lowercase(TR))?.let { CUR.containsKey(it.groupValues[2].removeSuffix(".")) } == true

    fun of(text: String, rates: Map<String, Double>?): Answer? {
        val q = text.trim().lowercase(TR)
        if (q.isEmpty() || q.length > 60) return null
        colour(q)?.let { return it }
        val m = ASK.find(q) ?: return null
        val value = num(m.groupValues[1]) ?: return null
        val from = m.groupValues[2].removeSuffix(".")
        val to = m.groupValues[3].trimEnd('.', '?')
        CUR[from]?.let { a ->
            val b = CUR[to] ?: if (a == "TRY") "USD" else "TRY"
            val x = rates?.get(a) ?: return null
            val y = rates[b] ?: return null
            if (a == b) return null
            val out = fmt(value / x * y, 2)
            return Answer("${fmt(value, 2)} $a = $out $b", out)
        }
        TEMP[from]?.let { a ->
            val b = TEMP[to] ?: if (a == 'C') 'F' else 'C'
            if (a == b) return null
            val c = when (a) { 'C' -> value; 'F' -> (value - 32) * 5 / 9; else -> value - 273.15 }
            val out = fmt(when (b) { 'C' -> c; 'F' -> c * 9 / 5 + 32; else -> c + 273.15 }, 1)
            return Answer("${fmt(value)} °$a = $out °$b".replace("°K", "K"), out)
        }
        val u = UNITS[from] ?: return null
        val w = UNITS[to] ?: return null
        if (u.first != w.first || from == to) return null
        val out = fmt(value * u.second / w.second)
        return Answer("${fmt(value)} $from = $out $to", out)
    }
}
