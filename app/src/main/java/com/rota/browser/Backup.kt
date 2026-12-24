package com.rota.browser

import android.app.Activity
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encrypted .rota backups, the same file as the desktop's (src/main/backup.js):
 * "ROTABAK1" | salt (16) | iv (12) | GCM tag (16) | AES-256-GCM(gzip(JSON)), key = scrypt(password).
 * Unlike the desktop's, the phone's file also holds the saved passwords.
 */
object Backup {
    private val MAGIC = "ROTABAK1".toByteArray()

    private fun cipher(mode: Int, pass: String, salt: ByteArray, iv: ByteArray) =
        Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, SecretKeySpec(Sync.scrypt(pass.toByteArray(), salt, 32768, 8, 1, 32), "AES"), GCMParameterSpec(128, iv)) }

    fun seal(text: String, pass: String): ByteArray {
        val r = SecureRandom()
        val salt = ByteArray(16).also { r.nextBytes(it) }
        val iv = ByteArray(12).also { r.nextBytes(it) }
        val zip = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(text.toByteArray()) } }.toByteArray()
        val c = cipher(Cipher.ENCRYPT_MODE, pass, salt, iv).doFinal(zip)
        val n = c.size - 16
        return MAGIC + salt + iv + c.copyOfRange(n, c.size) + c.copyOf(n)
    }

    /** Null: not a Rota backup. Throws when the password is wrong or the file was changed. */
    fun open(b: ByteArray, pass: String): String? {
        if (b.size < 52 || !b.copyOf(8).contentEquals(MAGIC)) return null
        val zip = cipher(Cipher.DECRYPT_MODE, pass, b.copyOfRange(8, 24), b.copyOfRange(24, 36)).doFinal(b.copyOfRange(52, b.size) + b.copyOfRange(36, 52))
        return String(GZIPInputStream(ByteArrayInputStream(zip)).use { it.readNBytesOrLess(200_000_000) })
    }

    private fun collect(wallet: JSONObject) = JSONObject().put("app", "Rota").put("version", "android-" + BuildConfig.VERSION_NAME).put("created", System.currentTimeMillis())
        .put("phone", Prefs.export()).also { Db.it.export(it) }
        .put("logins", JSONArray().apply { Vault.all().forEach { put(JSONObject().put("origin", it.origin).put("username", it.user).put("password", it.pass)) } })
        .put("wallet", wallet)

    /** The card numbers can only be read right after unlocking, so they are taken first. */
    fun export(act: BrowserActivity) = Gate.strong(act, t("Yedek almak için kilidi aç"), t("Şifrelerin ve kartların da yedeğe girer")) {
        io {
            val w = try { Wallet.export() } catch (e: Exception) { null }
            ui { if (w != null) export(act, w) else act.confirm(t("Kartlar açılamıyor"), t("Yedek kartların olmadan alınsın mı?"), "Kartsız al") { export(act, JSONObject()) } }
        }
    }

    private fun export(act: BrowserActivity, wallet: JSONObject) {
        val a = act.secretInput("Yedek parolası (en az 8 karakter)")
        val b = act.secretInput("Parolayı yeniden yaz")
        lateinit var s: Sheet
        s = object : Sheet(act, t("Şifreli yedek al"), build = {
            note(t("Yer imleri, geçmiş, notlar, ayarlar, şifreler, kartlar ve adresin tek dosyaya konur. Dosyayı yalnız bu parola açar; parolayı unutursan dosya bir işe yaramaz."))
            add(a)
            add(b, t = 10)
            add(act.button("Yedeği kaydet") {
                val p = a.text.toString()
                if (p.length < 8) { a.error = t("En az 8 karakter olmalı"); return@button }
                if (p != b.text.toString()) { b.error = t("İki parola aynı değil"); return@button }
                s.done { save(act, p, wallet) }
            }, t = 14, b = 4)
        }) { override val secret = true }
        s.show()
        a.showKeyboard()
    }

    private fun save(act: BrowserActivity, pass: String, wallet: JSONObject) {
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/octet-stream")
            .putExtra(Intent.EXTRA_TITLE, "Rota-yedek-" + SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) + ".rota")
        val ok = act.forResult(i) { r, d ->
            val u = d?.data
            if (r != Activity.RESULT_OK || u == null) return@forResult
            io {
                val good = try {
                    val bytes = seal(collect(wallet).toString(), pass)
                    act.contentResolver.openOutputStream(u, "wt")!!.use { it.write(bytes) }
                    true
                } catch (e: Exception) {
                    android.util.Log.w("Rota", "backup: ${e.javaClass.simpleName}")
                    false
                }
                ui { act.toast(t(if (good) "Yedek kaydedildi" else "Yedek alınamadı")) }
            }
        }
        if (!ok) act.toast(t("Dosya seçici açılamadı"))
    }

    fun import(act: BrowserActivity) = Gate.ask(act, t("Yedeği geri yüklemek için kilidi aç")) {
        act.forResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")) { r, d ->
            val u = d?.data
            if (r != Activity.RESULT_OK || u == null) return@forResult
            io {
                val b = try { act.contentResolver.openInputStream(u)!!.use { it.readNBytesOrLess(100_000_000) } } catch (e: Exception) { null }
                ui { if (b == null || b.size < 52 || !b.copyOf(8).contentEquals(MAGIC)) act.toast(t("Bu dosya bir Rota yedeği değil")) else password(act, b) }
            }
        }
    }

    private fun password(act: BrowserActivity, b: ByteArray) {
        val p = act.secretInput("Yedek parolası")
        object : Sheet(act, t("Yedeği geri yükle"), build = {
            note(t("Yedektekiler şimdikilere eklenir; bu telefondaki hiçbir şey silinmez."))
            add(p)
            buttons("Geri yükle", "Vazgeç") {
                val pass = p.text.toString()
                act.toast(t("Yedek açılıyor…"))
                io {
                    val o = try { JSONObject(open(b, pass)!!) } catch (e: Exception) { null }
                    if (o == null) return@io ui { act.toast(t("Parola yanlış ya da dosya bozuk")); password(act, b) }
                    val n = restore(o)
                    ui {
                        act.rebuild()
                        Watch.plan(act)
                        act.toast(t("Geri yüklendi: %s yer imi, %s şifre", n.first, n.second))
                        o.optJSONObject("wallet")?.let { w -> cards(act, w) }
                    }
                }
            }
        }) { override val secret = true }.show()
        p.showKeyboard()
    }

    private fun cards(act: BrowserActivity, w: JSONObject) {
        fun put() = io { val n = try { Wallet.import(w) } catch (e: Exception) { -1 }; ui { if (n != 0) act.toast(if (n > 0) t("%s kart geri yüklendi", n) else t("Kartlar geri yüklenemedi")) } }
        if ((w.optJSONArray("cards")?.length() ?: 0) == 0) put() else Gate.strong(act, t("Yedekteki kartları ekle"), t("Kartlar bu telefonun kilidiyle saklanır")) { put() }
    }

    private fun restore(o: JSONObject): Pair<Int, Int> {
        o.optJSONObject("phone")?.let { Prefs.import(it) }
        val marks = Db.it.import(o)
        val a = o.optJSONArray("logins") ?: JSONArray()
        val have = try { Vault.all() } catch (e: Locker.Broken) { return marks to 0 }
        // What is on the phone now is newer than the backup: only missing logins are added.
        val list = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.mapNotNull { l ->
            val origin = Secrets.origin(l.optString("origin"))
            val p = l.optString("password")
            if (origin == null || p.isEmpty()) null else Triple(origin, l.optString("username"), p)
        }.filter { (origin, user, _) -> have.none { it.origin == origin && it.user == user } }
        if (list.isNotEmpty()) Vault.add(list)
        return marks to list.size
    }
}
