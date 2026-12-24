package com.rota.browser

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class Entry(val id: Long, val url: String, val title: String, val time: Long, val folder: String? = null)

class Note(val id: Long, val text: String, val source: String?, val time: Long)
class Later(val id: Long, val url: String, val title: String, val time: Long, val read: Boolean, val offline: Boolean)
class SavedTabs(val id: Long, val name: String, val tabs: List<Pair<String, String>>, val time: Long)

/** History, bookmarks, notes and lists. A private window only reads history, it never adds to it. */
class Db private constructor(ctx: Context) : SQLiteOpenHelper(ctx, "rota.db", null, 3) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE history(id INTEGER PRIMARY KEY, url TEXT NOT NULL, title TEXT NOT NULL, time INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX h_time ON history(time)")
        db.execSQL("CREATE INDEX h_url ON history(url)")
        db.execSQL("CREATE TABLE bookmarks(id INTEGER PRIMARY KEY, url TEXT NOT NULL UNIQUE, title TEXT NOT NULL, folder TEXT, time INTEGER NOT NULL)")
        onUpgrade(db, 1, 3)
    }

    override fun onUpgrade(db: SQLiteDatabase, a: Int, b: Int) {
        if (a < 2) {
            db.execSQL("CREATE TABLE notes(id INTEGER PRIMARY KEY, text TEXT NOT NULL, source TEXT, time INTEGER NOT NULL)")
            db.execSQL("CREATE TABLE reading(id INTEGER PRIMARY KEY, url TEXT NOT NULL UNIQUE, title TEXT NOT NULL, time INTEGER NOT NULL, read INTEGER NOT NULL DEFAULT 0, article TEXT)")
            db.execSQL("CREATE TABLE sessions(id INTEGER PRIMARY KEY, name TEXT NOT NULL, tabs TEXT NOT NULL, time INTEGER NOT NULL)")
            db.execSQL("CREATE TABLE marks(id INTEGER PRIMARY KEY, page TEXT NOT NULL, text TEXT NOT NULL)")
            db.execSQL("CREATE INDEX m_page ON marks(page)")
            db.execSQL("CREATE TABLE hidden(host TEXT NOT NULL, selector TEXT NOT NULL, UNIQUE(host, selector))")
            db.execSQL("CREATE TABLE video(key TEXT PRIMARY KEY, at REAL NOT NULL, time INTEGER NOT NULL)")
            db.execSQL("CREATE TABLE usage(day TEXT NOT NULL, host TEXT NOT NULL, sec INTEGER NOT NULL, PRIMARY KEY(day, host))")
        }
        if (a < 3) {
            db.execSQL("CREATE TABLE prices(url TEXT PRIMARY KEY, title TEXT NOT NULL, currency TEXT NOT NULL, points TEXT NOT NULL, seen INTEGER NOT NULL)")
            db.execSQL("CREATE TABLE watch(id INTEGER PRIMARY KEY AUTOINCREMENT, url TEXT NOT NULL, title TEXT NOT NULL, kind TEXT NOT NULL, every INTEGER NOT NULL, checked INTEGER NOT NULL DEFAULT 0, last TEXT NOT NULL DEFAULT '', news TEXT NOT NULL DEFAULT '', unseen INTEGER NOT NULL DEFAULT 0, fails INTEGER NOT NULL DEFAULT 0, UNIQUE(url, kind))")
        }
    }

    private fun <T> Cursor.all(f: (Cursor) -> T): List<T> = use { c -> buildList { while (c.moveToNext()) add(f(c)) } }
    private fun like(q: String) = "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"

    fun visit(address: String, name: String) {
        val url = Urls.quiet(address)
        val title = if (url == address) name else name.takeIf { it != address } ?: ""
        val now = System.currentTimeMillis()
        val db = writableDatabase
        db.rawQuery("SELECT id, url, time FROM history ORDER BY time DESC LIMIT 1", null).use { c ->
            if (c.moveToFirst() && c.getString(1) == url && now - c.getLong(2) < 60000) {
                if (title.isNotEmpty()) db.execSQL("UPDATE history SET title=? WHERE id=?", arrayOf<Any>(title, c.getLong(0)))
                return
            }
        }
        db.insert("history", null, ContentValues().apply { put("url", url); put("title", title.ifEmpty { url }); put("time", now) })
        db.execSQL("DELETE FROM history WHERE id <= (SELECT MAX(id) FROM history) - 20000")
    }

    fun retitle(url: String, title: String) =
        writableDatabase.execSQL("UPDATE history SET title=? WHERE id=(SELECT id FROM history WHERE url=? ORDER BY time DESC LIMIT 1)", arrayOf(title, url))

    fun history(q: String, limit: Int = 500): List<Entry> {
        val l = like(q)
        return readableDatabase.rawQuery("SELECT id,url,title,time FROM history WHERE url LIKE ? ESCAPE '\\' OR title LIKE ? ESCAPE '\\' ORDER BY time DESC LIMIT $limit", arrayOf(l, l))
            .all { Entry(it.getLong(0), it.getString(1), it.getString(2), it.getLong(3)) }
    }

    /** Address-bar matches: most visited first, one row per address. */
    fun match(q: String, limit: Int): List<Entry> {
        val l = like(q)
        return readableDatabase.rawQuery(
            "SELECT MAX(id),url,title,MAX(time),COUNT(*) n FROM history WHERE url LIKE ? ESCAPE '\\' OR title LIKE ? ESCAPE '\\' GROUP BY url ORDER BY n DESC, 4 DESC LIMIT $limit", arrayOf(l, l),
        ).all { Entry(it.getLong(0), it.getString(1), it.getString(2), it.getLong(3)) }
    }

    /** Most visited sites of the last 60 days (one per site). */
    fun top(limit: Int): List<Entry> {
        val seen = HashSet<String>()
        return readableDatabase.rawQuery("SELECT MAX(id),url,title,MAX(time),COUNT(*) n FROM history WHERE time>? GROUP BY url HAVING n>1 ORDER BY n DESC LIMIT 60", arrayOf((System.currentTimeMillis() - 60L * 86400000).toString()))
            .all { Entry(it.getLong(0), it.getString(1), it.getString(2), it.getLong(3)) }
            .filter { !it.url.contains("/search?") && seen.add(Urls.site(Urls.host(it.url))) }.take(limit)
    }

    fun deleteHistory(id: Long) = writableDatabase.delete("history", "id=?", arrayOf(id.toString()))
    fun clearHistory(since: Long) = writableDatabase.delete("history", "time>=?", arrayOf(since.toString()))

    fun bookmarks(q: String = ""): List<Entry> {
        val l = like(q)
        return readableDatabase.rawQuery("SELECT id,url,title,time,folder FROM bookmarks WHERE url LIKE ? ESCAPE '\\' OR title LIKE ? ESCAPE '\\' ORDER BY folder IS NOT NULL, folder, time DESC", arrayOf(l, l))
            .all { Entry(it.getLong(0), it.getString(1), it.getString(2), it.getLong(3), it.getString(4)) }
    }

    fun isBookmarked(url: String) = readableDatabase.rawQuery("SELECT 1 FROM bookmarks WHERE url=?", arrayOf(url)).use { it.moveToFirst() }

    fun addBookmark(url: String, title: String, folder: String? = null): Boolean =
        writableDatabase.insertWithOnConflict("bookmarks", null, ContentValues().apply {
            put("url", url); put("title", title.ifEmpty { url }); put("folder", folder); put("time", System.currentTimeMillis())
        }, SQLiteDatabase.CONFLICT_IGNORE) >= 0

    fun editBookmark(id: Long, title: String, url: String) = writableDatabase.updateWithOnConflict("bookmarks", ContentValues().apply { put("title", title); put("url", url) }, "id=?", arrayOf(id.toString()), SQLiteDatabase.CONFLICT_IGNORE)
    fun removeBookmark(url: String) = writableDatabase.delete("bookmarks", "url=?", arrayOf(url))

    // ---------------------------------------------------------------- notes
    fun notes(q: String): List<Note> = readableDatabase.rawQuery("SELECT id,text,source,time FROM notes WHERE text LIKE ? ESCAPE '\\' ORDER BY time DESC", arrayOf(like(q))).all { Note(it.getLong(0), it.getString(1), it.getString(2), it.getLong(3)) }

    fun saveNote(id: Long?, text: String, source: String? = null): Long {
        val v = ContentValues().apply { put("text", text.take(100000)); put("time", System.currentTimeMillis()); if (source != null) put("source", source) }
        if (id != null && writableDatabase.update("notes", v, "id=?", arrayOf(id.toString())) > 0) return id
        return writableDatabase.insert("notes", null, v)
    }

    fun deleteNote(id: Long) = writableDatabase.delete("notes", "id=?", arrayOf(id.toString()))

    // ---------------------------------------------------------------- reading list
    fun later(q: String = ""): List<Later> = like(q).let { l ->
        readableDatabase.rawQuery("SELECT id,url,title,time,read,article IS NOT NULL FROM reading WHERE url LIKE ? ESCAPE '\\' OR title LIKE ? ESCAPE '\\' ORDER BY read, time DESC", arrayOf(l, l)).all { Later(it.getLong(0), it.getString(1), it.getString(2), it.getLong(3), it.getInt(4) != 0, it.getInt(5) != 0) }
    }

    fun addLater(url: String, title: String, article: String?) = writableDatabase.insertWithOnConflict("reading", null, ContentValues().apply {
        put("url", url); put("title", title.ifEmpty { url }); put("time", System.currentTimeMillis()); put("read", 0); put("article", article?.takeIf { it.length < 900000 })
    }, SQLiteDatabase.CONFLICT_REPLACE)

    /** The saved article; read in pieces, a row larger than the cursor window (2 MB) can't be read at once. */
    fun article(id: Long): String? {
        val out = StringBuilder()
        while (true) {
            val part = readableDatabase.rawQuery("SELECT substr(article, ${out.length + 1}, 200000) FROM reading WHERE id=?", arrayOf(id.toString())).use { if (it.moveToFirst()) it.getString(0) else null }
            if (part.isNullOrEmpty()) return out.toString().ifEmpty { null }
            out.append(part)
        }
    }

    fun setRead(id: Long, read: Boolean) = writableDatabase.update("reading", ContentValues().apply { put("read", if (read) 1 else 0) }, "id=?", arrayOf(id.toString()))
    fun removeLater(id: Long) = writableDatabase.delete("reading", "id=?", arrayOf(id.toString()))

    // ---------------------------------------------------------------- saved sets of tabs
    fun sessions(): List<SavedTabs> = readableDatabase.rawQuery("SELECT id,name,tabs,time FROM sessions ORDER BY time DESC", null).all { SavedTabs(it.getLong(0), it.getString(1), tabList(org.json.JSONArray(it.getString(2))), it.getLong(3)) }
    private fun tabList(a: org.json.JSONArray) = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { it.optString("title") to it.optString("url") }.filter { Urls.isWeb(it.second) }
    private fun tabText(l: List<Pair<String, String>>) = org.json.JSONArray().apply { l.forEach { (n, u) -> put(org.json.JSONObject().put("title", n).put("url", u)) } }
    fun saveSession(name: String, tabs: List<Pair<String, String>>, time: Long = System.currentTimeMillis()) = writableDatabase.insert("sessions", null, ContentValues().apply { put("name", name.take(80)); put("tabs", tabText(tabs.take(300)).toString()); put("time", time) })
    fun deleteSession(id: Long) = writableDatabase.delete("sessions", "id=?", arrayOf(id.toString()))

    // ---------------------------------------------------------------- marked passages, hidden parts, videos
    private fun page(url: String) = url.substringBefore('#').substringBefore('?').take(1000)
    fun marks(url: String): List<String> = readableDatabase.rawQuery("SELECT text FROM marks WHERE page=?", arrayOf(page(url))).all { it.getString(0) }
    fun addMark(url: String, text: String) = writableDatabase.insert("marks", null, ContentValues().apply { put("page", page(url)); put("text", text.take(5000)) })
    fun clearMarks(url: String) = writableDatabase.delete("marks", "page=?", arrayOf(page(url)))

    fun hidden(host: String): List<String> = readableDatabase.rawQuery("SELECT selector FROM hidden WHERE host=? LIMIT 100", arrayOf(host)).all { it.getString(0) }
    fun hide(host: String, selector: String) = writableDatabase.insertWithOnConflict("hidden", null, ContentValues().apply { put("host", host); put("selector", selector) }, SQLiteDatabase.CONFLICT_IGNORE)
    fun unhide(host: String) = writableDatabase.delete("hidden", "host=?", arrayOf(host))

    fun videoAt(key: String): Double = readableDatabase.rawQuery("SELECT at FROM video WHERE key=?", arrayOf(key)).use { if (it.moveToFirst()) it.getDouble(0) else 0.0 }
    fun setVideo(key: String, at: Double) {
        writableDatabase.insertWithOnConflict("video", null, ContentValues().apply { put("key", key); put("at", at); put("time", System.currentTimeMillis()) }, SQLiteDatabase.CONFLICT_REPLACE)
        if (at.toInt() % 7 == 0) writableDatabase.execSQL("DELETE FROM video WHERE time < ? OR key NOT IN (SELECT key FROM video ORDER BY time DESC LIMIT 300)", arrayOf<Any>(System.currentTimeMillis() - 30L * 86400000))
    }

    // ---------------------------------------------------------------- time spent on sites
    fun spend(day: String, host: String, sec: Int) {
        writableDatabase.execSQL("INSERT OR IGNORE INTO usage VALUES(?,?,0)", arrayOf<Any>(day, host))
        writableDatabase.execSQL("UPDATE usage SET sec=sec+? WHERE day=? AND host=?", arrayOf<Any>(sec, day, host))
    }

    fun spent(day: String, host: String): Int = readableDatabase.rawQuery("SELECT sec FROM usage WHERE day=? AND host=?", arrayOf(day, host)).use { if (it.moveToFirst()) it.getInt(0) else 0 }
    fun spentSince(day: String): List<Pair<String, Int>> = readableDatabase.rawQuery("SELECT host, SUM(sec) s FROM usage WHERE day>=? GROUP BY host ORDER BY s DESC LIMIT 60", arrayOf(day)).all { it.getString(0) to it.getInt(1) }
    fun clearSpent() = writableDatabase.delete("usage", null, null)

    // ---------------------------------------------------------------- prices and watched pages
    private fun priceRow(c: Cursor): Price? {
        val a = org.json.JSONArray(c.getString(3))
        val pts = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { it.optString("d") to it.optDouble("p") }
        return if (pts.isEmpty()) null else Price(c.getString(0), c.getString(1), c.getString(2), pts, c.getLong(4))
    }

    fun prices(q: String = ""): List<Price> = like(q).let { l -> readableDatabase.rawQuery("SELECT url,title,currency,points,seen FROM prices WHERE url LIKE ? ESCAPE '\\' OR title LIKE ? ESCAPE '\\' ORDER BY seen DESC", arrayOf(l, l)).all { priceRow(it) }.filterNotNull() }

    /** One point a day, the last 120 days on which it was seen; the 300 products seen last. */
    @Synchronized
    fun addPrice(url: String, title: String, currency: String, price: Double): Price {
        val old = readableDatabase.rawQuery("SELECT url,title,currency,points,seen FROM prices WHERE url=?", arrayOf(url)).use { if (it.moveToFirst()) priceRow(it) else null }
        val day = java.time.LocalDate.now().toString()
        val before = old?.takeIf { it.currency == currency }?.points ?: emptyList()
        val p = Price(url, title.ifEmpty { old?.title ?: url }, currency, (before.filter { it.first != day } + (day to price)).takeLast(120), System.currentTimeMillis())
        writableDatabase.insertWithOnConflict("prices", null, ContentValues().apply {
            put("url", url); put("title", p.title); put("currency", currency); put("seen", p.seen)
            put("points", org.json.JSONArray(p.points.map { org.json.JSONObject().put("d", it.first).put("p", it.second) }).toString())
        }, SQLiteDatabase.CONFLICT_REPLACE)
        writableDatabase.execSQL("DELETE FROM prices WHERE url NOT IN (SELECT url FROM prices ORDER BY seen DESC LIMIT 300)")
        return p
    }

    fun clearPrices(url: String? = null) = if (url == null) writableDatabase.delete("prices", "url NOT IN (SELECT url FROM watch)", null) else writableDatabase.delete("prices", "url=?", arrayOf(url))

    fun watched(): List<Watched> = readableDatabase.rawQuery("SELECT id,url,title,kind,every,checked,last,news,unseen,fails FROM watch ORDER BY unseen DESC, id DESC", null)
        .all { Watched(it.getLong(0), it.getString(1), it.getString(2), it.getString(3), it.getInt(4), it.getLong(5), it.getString(6), it.getString(7), it.getInt(8) != 0, it.getInt(9)) }

    fun watch(url: String, title: String, kind: String, every: Int, last: String): Long {
        writableDatabase.insertWithOnConflict("watch", null, ContentValues().apply { put("url", url); put("title", title.take(200)); put("kind", kind); put("every", every); put("last", last); if (last.isNotEmpty()) put("checked", System.currentTimeMillis()) }, SQLiteDatabase.CONFLICT_IGNORE)
        return readableDatabase.rawQuery("SELECT id FROM watch WHERE url=? AND kind=?", arrayOf(url, kind)).use { if (it.moveToFirst()) it.getLong(0) else -1 }
    }

    fun looked(id: Long, last: String, news: String?, fails: Int) = writableDatabase.update("watch", ContentValues().apply { put("checked", System.currentTimeMillis()); put("last", last); put("fails", fails); if (news != null) { put("news", news); put("unseen", 1) } }, "id=?", arrayOf(id.toString()))
    fun watchEvery(id: Long, every: Int) = writableDatabase.update("watch", ContentValues().apply { put("every", every) }, "id=?", arrayOf(id.toString()))
    fun seen(id: Long) = writableDatabase.update("watch", ContentValues().apply { put("unseen", 0) }, "id=?", arrayOf(id.toString()))
    fun unwatch(id: Long) = writableDatabase.delete("watch", "id=?", arrayOf(id.toString()))

    /** What a cleared history must not leave behind. */
    fun forgetTraces() {
        writableDatabase.delete("video", null, null)
        clearSpent()
        clearPrices()
    }

    // ---------------------------------------------------------------- backup (the desktop's field names)
    fun export(o: org.json.JSONObject) {
        fun list(l: List<org.json.JSONObject>) = org.json.JSONArray(l)
        fun obj(vararg p: Pair<String, Any?>) = org.json.JSONObject().apply { p.forEach { (k, v) -> put(k, v) } }
        o.put("bookmarks", list(bookmarks().map { obj("id" to it.id.toString(), "url" to it.url, "title" to it.title, "folder" to (it.folder ?: "")) }))
        o.put("history", list(history("", 20000).map { obj("url" to it.url, "title" to it.title, "time" to it.time) }))
        o.put("notes", list(notes("").map { obj("id" to it.id.toString(), "text" to it.text, "source" to it.source, "created" to it.time, "updated" to it.time) }))
        o.put("reading", list(later().map { obj("id" to it.id.toString(), "url" to it.url, "title" to it.title, "added" to it.time, "read" to it.read) }))
        o.put("sessions", list(sessions().map { obj("id" to it.id.toString(), "name" to it.name, "created" to it.time, "tabs" to tabText(it.tabs)) }))
        o.put("watched", list(watched().map { obj("url" to it.url, "title" to it.title, "kind" to it.kind, "every" to it.every) }))
    }

    /** Adds what is missing; returns the number of new bookmarks. */
    fun import(o: org.json.JSONObject): Int {
        fun each(k: String, f: (org.json.JSONObject) -> Unit) { o.optJSONArray(k)?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let(f) } }
        var n = 0
        val db = writableDatabase
        db.beginTransaction()
        try {
            each("bookmarks") { b -> if (Urls.isWeb(b.optString("url")) && addBookmark(b.getString("url"), b.optString("title"), b.optString("folder").ifEmpty { null })) n++ }
            val seen = history("", 20000).map { it.url to it.time }.toHashSet()
            each("history") { h -> if (Urls.isWeb(h.optString("url")) && (h.getString("url") to h.optLong("time")) !in seen) db.insert("history", null, ContentValues().apply { put("url", h.getString("url")); put("title", h.optString("title").ifEmpty { h.getString("url") }); put("time", h.optLong("time")) }) }
            val texts = notes("").map { it.text }.toHashSet()
            each("notes") { x -> if (x.optString("text").isNotBlank() && x.getString("text") !in texts) saveNote(null, x.getString("text"), x.optString("source").ifEmpty { null }) }
            val urls = later().map { it.url }.toHashSet()
            each("reading") { r -> if (Urls.isWeb(r.optString("url")) && r.getString("url") !in urls) addLater(r.getString("url"), r.optString("title"), null).also { id -> if (r.optBoolean("read")) setRead(id, true) } }
            val sets = sessions().map { it.name + it.time }.toHashSet()
            each("sessions") { s -> if (s.optString("name") + s.optLong("created") !in sets) s.optJSONArray("tabs")?.let { saveSession(s.optString("name"), tabList(it), s.optLong("created")) } }
            each("watched") { w -> if (Urls.isWeb(w.optString("url")) && w.optString("kind") in setOf("price", "page") && watched().size < Watch.MAX) watch(w.getString("url"), w.optString("title"), w.getString("kind"), w.optInt("every").takeIf { e -> Watch.EVERY.any { it.first == e } } ?: 360, "") }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return n
    }

    companion object {
        val it: Db by lazy { Db(App.it) }
    }
}
