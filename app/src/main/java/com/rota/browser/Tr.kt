package com.rota.browser

import android.content.Context
import java.util.Locale

/** Interface texts are written in Turkish in the code; en.tsv holds the English ones (like the desktop's strings.tsv). */
object Tr {
    private var table: Map<String, String> = emptyMap()
    var turkish = true
        private set

    fun init(ctx: Context) {
        turkish = when (Prefs.language) {
            "tr" -> true
            "en" -> false
            else -> Locale.getDefault().language == "tr"
        }
        table = if (turkish) emptyMap() else ctx.assets.open("en.tsv").bufferedReader().useLines { lines ->
            lines.mapNotNull { l -> l.split('\t').takeIf { p -> p.size == 2 }?.let { p -> p[0].replace("\\n", "\n") to p[1].replace("\\n", "\n") } }.toMap()
        }
    }

    val locale: Locale get() = if (turkish) Locale.forLanguageTag("tr-TR") else Locale.getDefault()
    fun get(s: String) = table[s] ?: s
}

/** "5 dk önce" in Rota's own language (Android's version follows the phone's). */
fun ago(time: Long): String {
    val m = (System.currentTimeMillis() - time) / 60000
    return when {
        m < 1 -> t("az önce")
        m < 60 -> t("%s dk önce", m)
        m < 1440 -> t("%s sa önce", m / 60)
        m < 10080 -> t("%s gün önce", m / 1440)
        else -> java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM, Tr.locale).format(java.util.Date(time))
    }
}

/** Translates; "%s" marks are filled in order. */
fun t(s: String, vararg args: Any): String {
    var out = Tr.get(s)
    for (a in args) out = out.replaceFirst("%s", a.toString())
    return out
}
