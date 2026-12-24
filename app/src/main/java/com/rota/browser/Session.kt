package com.rota.browser

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Tabs that belong together: a name and a colour (src/main/tabtools.js). */
class Group(val id: String, var name: String, var color: Int) {
    fun json(): JSONObject = JSONObject().put("id", id).put("name", name).put("color", color)

    companion object {
        val COLORS = longArrayOf(0xff8b5cf6, 0xff3b82f6, 0xff22c55e, 0xfff59e0b, 0xffef4444, 0xffec4899, 0xff14b8a6, 0xff94a3b8).map { it.toInt() }
    }
}

/** Open tabs on disk: a list plus one small file per tab with its back/forward history. */
class Session(private val act: BrowserActivity) {
    private val dir = File(act.filesDir, "tabs").apply { if (!act.isPrivate) mkdirs() }
    private var queued = false

    fun soon() {
        if (queued || act.isPrivate) return
        queued = true
        ui(3000) {
            queued = false
            if (!act.isDestroyed) save()
        }
    }

    fun save() {
        if (act.isPrivate) return
        val list = JSONArray()
        val states = ArrayList<Pair<String, ByteArray>>()
        for (t in act.tabs) {
            if (t.opening) continue
            list.put(JSONObject().put("id", t.id).put("url", Urls.quiet(t.url)).put("title", t.title).put("parent", t.parent ?: "").put("desktop", t.desktop).put("group", t.group?.json()))
            if (t.dirty) {
                if (t.payment) File(dir, t.id + ".bin").delete() else t.stateBytes()?.let { states.add(t.id to it) }
                t.dirty = false
            }
        }
        val text = JSONObject().put("current", act.current?.id ?: "").put("tabs", list).toString()
        io {
            synchronized(LOCK) {
                for ((id, b) in states) File(dir, "$id.bin").writeBytes(b)
                // Written beside the old list and swapped in, so a power cut can't lose the tabs.
                val tmp = File(dir, "tabs.json.tmp")
                tmp.writeText(text)
                tmp.renameTo(File(dir, "tabs.json"))
            }
        }
    }

    fun restore() {
        val o = try { JSONObject(File(dir, "tabs.json").readText()) } catch (e: Exception) { return }
        val a = o.optJSONArray("tabs") ?: return
        val ids = HashSet<String>()
        val groups = HashMap<String, Group>()
        for (i in 0 until a.length()) {
            val x = a.getJSONObject(i)
            val t = Tab(act, x.getString("id"), x.optString("url"), x.optString("title"))
            t.parent = x.optString("parent").ifEmpty { null }?.takeIf { it != "app" }
            t.desktop = x.optBoolean("desktop")
            t.group = x.optJSONObject("group")?.let { g -> groups.getOrPut(g.optString("id")) { Group(g.optString("id"), g.optString("name"), g.optInt("color")) } }
            ids.add(t.id)
            act.tabs.add(t)
        }
        act.current = act.tabs.firstOrNull { it.id == o.optString("current") } ?: act.tabs.lastOrNull()
        io {
            // After an update the pictures are taken anew: up to 1.1.0 one could show a screen of Rota itself.
            val updated = act.packageManager.getPackageInfo(act.packageName, 0).lastUpdateTime
            dir.listFiles()?.forEach { f -> if (f.extension == "webp" && f.lastModified() < updated) f.delete() }
            dir.listFiles()?.forEach { f -> if (f.name != "tabs.json" && f.name.substringBefore('.') !in ids && System.currentTimeMillis() - f.lastModified() > 60000) f.delete() }
        }
    }

    fun readState(t: Tab): ByteArray? = if (act.isPrivate) null else try { File(dir, t.id + ".bin").readBytes() } catch (e: Exception) { null }

    // Pictures of the last few tabs; the rest is read from disk when the grid needs it.
    private val pics = android.util.LruCache<String, Bitmap>(12)

    fun saveThumb(t: Tab, b: Bitmap) {
        pics.put(t.id, b)
        io { write(t, b) }
    }

    fun forgetPictures() = pics.evictAll()

    private fun write(t: Tab, b: Bitmap) {
        @Suppress("DEPRECATION")
        File(dir, t.id + ".webp").outputStream().use { b.compress(Bitmap.CompressFormat.WEBP, 70, it) }
    }

    fun thumb(t: Tab, cb: (Bitmap) -> Unit) {
        (t.thumb ?: pics.get(t.id))?.let { return cb(it) }
        if (act.isPrivate) return
        io {
            val b = BitmapFactory.decodeFile(File(dir, t.id + ".webp").path) ?: return@io
            ui { pics.put(t.id, b); cb(b) }
        }
    }

    fun forget(t: Tab) {
        if (!act.isPrivate) io { File(dir, t.id + ".bin").delete(); File(dir, t.id + ".webp").delete() }
    }

    companion object {
        private val LOCK = Any()
    }
}

/** Site icons: the ones pages gave us, and for the speed dial the same public icon service the desktop uses. */
object Icons {
    private val dir by lazy { File(App.it.cacheDir, "icons").apply { mkdirs() } }
    private val mem = android.util.LruCache<String, Bitmap>(80)
    private val missing = HashSet<String>()

    fun save(host: String, b: Bitmap) {
        val h = host.removePrefix("www.").removePrefix("m.")
        mem.put(h, b)
        io { File(dir, h).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }

    fun get(url: String, fetch: Boolean, cb: (Bitmap) -> Unit) {
        val h = Urls.shortHost(url)
        if (h.isEmpty()) return
        mem.get(h)?.let { return cb(it) }
        if (App.isPrivateProcess) return
        io {
            val f = File(dir, h)
            var b = if (f.exists()) BitmapFactory.decodeFile(f.path) else null
            if (b == null && fetch && synchronized(missing) { missing.add(h) }) {
                // The icon service doesn't know every site (Instagram): then the site itself is asked.
                for (from in listOf("https://icons.duckduckgo.com/ip3/$h.ico", "https://${Urls.host(url)}/favicon.ico")) {
                    val c = Route.open(from)
                    try {
                        c.connectTimeout = 8000
                        c.readTimeout = 8000
                        if (c.responseCode == 200) {
                            val bytes = c.inputStream.use { it.readNBytesOrLess(500_000) }
                            b = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                            if (b != null) f.writeBytes(bytes)
                        }
                    } catch (e: java.io.IOException) {
                        android.util.Log.i("Rota", "icon: ${e.javaClass.simpleName}")
                    } finally {
                        c.disconnect()
                    }
                    if (b != null) break
                }
            }
            if (b != null) ui { mem.put(h, b); cb(b) }
        }
    }

    fun clear() {
        mem.evictAll()
        io { dir.listFiles()?.forEach { it.delete() } }
    }

    /** Home-screen icon: the site's icon (or first letter) on Rota's colours. */
    fun tile(ctx: Context, icon: Bitmap?, name: String): Bitmap {
        val s = 324
        val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        if (icon != null && icon.width >= 24) {
            c.drawColor(-1)
            val r = s * .20f
            c.drawBitmap(icon, null, RectF(s / 2 - r, s / 2 - r, s / 2 + r, s / 2 + r), p)
        } else {
            p.shader = LinearGradient(0f, 0f, s.toFloat(), s.toFloat(), 0xff6d3bff.toInt(), 0xffe23fa0.toInt(), Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, s.toFloat(), s.toFloat(), p)
            p.shader = null
            p.color = -1
            p.textSize = s * .34f
            p.textAlign = Paint.Align.CENTER
            p.typeface = MEDIUM
            c.drawText(name.take(1).uppercase(Tr.locale), s / 2f, s / 2f + p.textSize * .35f, p)
        }
        return b
    }
}
