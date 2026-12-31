package com.vesper28.gargantua.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import com.vesper28.gargantua.alarm.Alarms
import com.vesper28.gargantua.alarm.Ringing
import com.vesper28.gargantua.sync.SyncWorker
import com.vesper28.gargantua.widget.refreshWidget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@Dao
interface ItemDao {
    @Query("SELECT * FROM items WHERE deleted = 0 ORDER BY ord, updatedAt, id")
    fun live(): Flow<List<Item>>

    @Query("SELECT * FROM items ORDER BY ord, updatedAt, id")
    suspend fun all(): List<Item>

    @Query("SELECT * FROM items WHERE id = :id")
    suspend fun get(id: String): Item?

    @Query("SELECT * FROM items WHERE dirty = 1")
    suspend fun dirty(): List<Item>

    @Query("SELECT COUNT(*) FROM items")
    suspend fun count(): Int

    @Upsert
    suspend fun put(item: Item)

    @Upsert
    suspend fun putAll(items: List<Item>)

    @Query("DELETE FROM items WHERE id LIKE 'seed-%' AND id NOT IN (:keep)")
    suspend fun dropSeed(keep: List<String>)
}

@Database(entities = [Item::class], version = 1, exportSchema = false)
abstract class Db : RoomDatabase() {
    abstract fun items(): ItemDao

    companion object {
        @Volatile private var instance: Db? = null
        fun get(context: Context): Db = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, Db::class.java, "gargantua.db")
                .build().also { instance = it }
        }
    }
}

class Store(context: Context) {
    private val app = context.applicationContext
    val dao = Db.get(app).items()
    val dir: File = File(app.filesDir, "files").apply { mkdirs() }

    fun file(name: String) = File(dir, name)

    /** Imports the starter content once, into an empty database. */
    suspend fun seed() = lock.withLock {
        withContext(Dispatchers.IO) {
            val prefs = app.getSharedPreferences("app", Context.MODE_PRIVATE)
            if (prefs.getBoolean("seeded", false)) return@withContext
            if (dao.count() == 0) {
                app.assets.list("files").orEmpty().forEach { name ->
                    app.assets.open("files/$name").use { input -> file(name).outputStream().use { input.copyTo(it) } }
                }
                dao.putAll(Logic.parseSeed(app.assets.open("seed.json").use { it.readBytes().decodeToString() }))
            }
            prefs.edit().putBoolean("seeded", true).apply()
        }
    }

    private suspend fun changed() {
        Alarms.rearm(app)
        refreshWidget(app)
        SyncWorker.now(app)
    }

    suspend fun tick(blockId: String, lineId: String) {
        lock.withLock { dao.get(blockId)?.let { dao.put(Logic.toggle(it, lineId, System.currentTimeMillis())) } }
        changed()
    }

    suspend fun notToday(id: String) {
        lock.withLock {
            val item = dao.get(id) ?: return@withLock
            val body = item.json().put("not_today", LocalDate.now().toString())
            dao.put(item.copy(body = body.toString(), updatedAt = System.currentTimeMillis(), dirty = true))
        }
        changed()
    }

    private suspend fun addDrop(title: String, type: String, text: String, files: List<Pair<String, String>>, about: String): String {
        val now = System.currentTimeMillis()
        val body = JSONObject().put("type", type).put("text", text)
        if (about.isNotEmpty()) body.put("about", about)
        body.put("files", JSONArray().apply {
            files.forEach { (name, mime) -> put(JSONObject().put("name", name).put("mime", mime)) }
        })
        val id = "drop-${UUID.randomUUID()}"
        dao.put(Item(id, "drop", title = title, body = body.toString(), updatedAt = now, dirty = true))
        return id
    }

    suspend fun dropText(text: String, about: String = ""): String {
        val t = text.trim()
        if (t.isEmpty()) return ""
        val link = Regex("^https?://\\S+$").matches(t)
        return addDrop(t.lineSequence().first().take(80), if (link) "link" else "text", t, emptyList(), about).also { changed() }
    }

    suspend fun dropVoice(recording: File, about: String = "") {
        if (!recording.exists() || recording.length() == 0L) return
        addDrop("Voice note", "voice", "", listOf(recording.name to "audio/mp4"), about)
        changed()
    }

    /** Copies everything shared in, at once, so it is safe even with no signal. Returns how many were saved. */
    suspend fun dropShared(uris: List<Uri>, text: String): Int = withContext(Dispatchers.IO) {
        var saved = 0
        var caption = text
        uris.forEach { uri ->
            runCatching {
                // Only content handed over by another app, never a path into our own storage.
                require(uri.scheme == "content" && uri.authority != "${app.packageName}.fileprovider")
                val mime = app.contentResolver.getType(uri) ?: "application/octet-stream"
                val shown = app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: "file"
                val name = UUID.randomUUID().toString().take(8) + "-" +
                    shown.replace(Regex("[^A-Za-z0-9._ -]"), "_").takeLast(80)
                app.contentResolver.openInputStream(uri)!!.use { input -> file(name).outputStream().use { input.copyTo(it) } }
                val type = when {
                    mime.startsWith("image/") -> "image"
                    mime == "application/pdf" -> "pdf"
                    mime.startsWith("audio/") -> "voice"
                    else -> "file"
                }
                addDrop(shown, type, caption, listOf(name to mime), "")
                caption = ""
                saved++
            }
        }
        if (saved > 0) changed() else if (uris.isEmpty() && text.isNotBlank()) {
            dropText(text)
            saved = 1
        }
        saved
    }

    suspend fun delete(id: String) {
        lock.withLock {
            val item = dao.get(id) ?: return@withLock
            Logic.filesOf(item).forEach { file(it).delete() }
            dao.put(item.copy(deleted = true, updatedAt = System.currentTimeMillis(), dirty = true))
        }
        changed()
    }

    /** Writes [item] as changed here. */
    suspend fun save(item: Item) {
        lock.withLock { dao.put(item.copy(deleted = false, updatedAt = System.currentTimeMillis(), dirty = true)) }
        changed()
    }

    /** Changes a body in place, so fields this version doesn't know are kept. [fresh] makes a missing row. */
    suspend fun update(id: String, fresh: Item? = null, notify: Boolean = true, change: (JSONObject) -> Unit) {
        lock.withLock {
            val item = dao.get(id)?.takeIf { !it.deleted } ?: fresh?.let { f -> dao.get(id)?.copy(body = f.body, title = f.title, parent = f.parent) ?: f } ?: return@withLock
            val body = item.json()
            change(body)
            dao.put(item.copy(body = body.toString(), deleted = false, updatedAt = System.currentTimeMillis(), dirty = true))
        }
        if (notify) changed()
    }

    suspend fun rename(id: String, title: String) {
        write(id) { it.copy(title = title) }
    }

    /** Deletes a row but keeps its files, so undo brings everything back. */
    suspend fun remove(id: String): Item? = write(id) { it.copy(deleted = true) }

    suspend fun newId(kind: String) = "$kind-${UUID.randomUUID()}"

    /** A page made the first time it is needed, with the same id on every device. */
    suspend fun page(id: String, title: String, icon: String): Item {
        dao.all().firstOrNull { !it.deleted && it.kind == "page" && (it.id == id || it.id == "seed-$id" || it.title == title) }?.let { return it }
        val ord = (dao.all().filter { it.kind == "page" }.maxOfOrNull { it.ord } ?: 0) + 1
        val page = Item(id, "page", ord = ord, title = title, body = JSONObject().put("icon", icon).toString())
        save(page)
        return page
    }

    suspend fun addBlock(page: String, body: JSONObject, tab: String = "", title: String = "", id: String = ""): String {
        val key = id.ifEmpty { newId("block") }
        val ord = (dao.all().filter { it.parent == page }.maxOfOrNull { it.ord } ?: 0) + 1
        if (tab.isNotEmpty()) body.put("tab", tab)
        save(Item(key, "block", page, ord, title, body.toString()))
        return key
    }

    /** Adds a line to the tab's tick list, making one if there is none. Returns (block, line). */
    suspend fun addLine(page: String, text: String, tab: String = "", block: String = ""): Pair<String, String> {
        val now = System.currentTimeMillis()
        val line = newId("line")
        val target = block.ifEmpty {
            dao.all().filter { !it.deleted && it.parent == page && it.json().str("type") == "ticks" && (tab.isEmpty() || it.json().str("tab") == tab) }
                .lastOrNull()?.id.orEmpty()
        }.ifEmpty { addBlock(page, JSONObject().put("type", "ticks"), tab) }
        update(target) { Edits.addLine(it, line, text, now) }
        return target to line
    }

    suspend fun addTitle(kind: String, title: String, state: String = "todo"): String {
        val id = newId(kind)
        save(Item(id, kind, title = title.trim(), body = JSONObject().put("state", state).put("found", 0).toString()))
        return id
    }

    /** A name in one of the lists by name, made if new. Returns its id. */
    suspend fun addName(page: String, name: String): String {
        val block = "$page-list"
        var found = ""
        update(block, Item(block, "block", page, body = """{"type":"groups","groups":[]}""")) { o ->
            val groups = Edits.list(o, "groups")
            found = groups.firstOrNull { it.str("name").equals(name, true) }?.str("id") ?: "name-${UUID.randomUUID()}".also { new ->
                Edits.put(o, "groups", groups + JSONObject().put("id", new).put("name", name).put("lines", JSONArray()))
            }
        }
        return found
    }

    suspend fun addUnder(page: String, group: String, text: String): String {
        val line = newId("line")
        update("$page-list") { o ->
            Edits.list(o, "groups").firstOrNull { it.str("id") == group }?.let { Edits.addLine(it, line, text, System.currentTimeMillis()) }
        }
        return line
    }

    /** The next trip with a Packing tab: the soonest one with a day still to come. */
    suspend fun packingPage(): Pair<String, String>? {
        val all = dao.all().filter { !it.deleted }
        val today = LocalDate.now().toString()
        return all.filter { it.kind == "page" }.mapNotNull { p ->
            val tabs = p.json().optJSONArray("tabs")
            val tab = (0 until (tabs?.length() ?: 0)).map { tabs!!.optString(it) }.firstOrNull { it.equals("Packing", true) } ?: return@mapNotNull null
            val next = all.filter { it.parent == p.id }.flatMap { Edits.list(it.json(), "days") }.map { it.str("date") }.filter { it >= today }.minOrNull()
            Triple(p.id, tab, next ?: "9999")
        }.minByOrNull { it.third }?.let { it.first to it.second }
    }

    /** Copies a picked file into storage. Returns (stored name, shown name, type). */
    suspend fun keep(uri: Uri): Triple<String, String, String>? = withContext(Dispatchers.IO) {
        runCatching {
            require(uri.scheme == "content" && uri.authority != "${app.packageName}.fileprovider")
            val mime = app.contentResolver.getType(uri) ?: "application/octet-stream"
            val shown = app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: "file"
            val name = UUID.randomUUID().toString().take(8) + "-" + shown.replace(Regex("[^A-Za-z0-9._ -]"), "_").takeLast(80)
            app.contentResolver.openInputStream(uri)!!.use { input -> file(name).outputStream().use { input.copyTo(it) } }
            Triple(name, shown, mime)
        }.getOrNull()
    }

    fun fileBlock(name: String, shown: String, mime: String): JSONObject =
        if (mime.startsWith("image/")) JSONObject().put("type", "picture").put("file", name)
        else JSONObject().put("type", "pdf").put("file", name).put("name", shown)

    /** Moves a dropped item onto a page: files as blocks, words as a tick line or a text. */
    suspend fun moveDrop(drop: Item, page: String, tab: String) {
        val files = drop.json().optJSONArray("files").objects()
        val text = drop.json().str("text")
        files.forEach { f -> addBlock(page, fileBlock(f.str("name"), drop.title, f.str("mime")), tab) }
        if (text.isNotEmpty()) {
            val ticks = dao.all().any { !it.deleted && it.parent == page && it.json().str("type") == "ticks" && (tab.isEmpty() || it.json().str("tab") == tab) }
            if (ticks && files.isEmpty()) addLine(page, text, tab) else addBlock(page, JSONObject().put("type", "text").put("text", text), tab)
        }
        remove(drop.id)
    }

    /** Puts a filed line where it belongs. Returns where it went and how to take it back; null when unsure. */
    suspend fun file(filed: Filed): Pair<String, suspend () -> Unit>? {
        suspend fun line(page: Item, tab: String = ""): suspend () -> Unit {
            val (block, id) = addLine(page.id, filed.text, tab)
            return { update(block) { o -> Edits.put(o, "lines", Edits.list(o, "lines").filter { it.str("id") != id }) } }
        }
        return when (filed) {
            is Filed.Watch -> addTitle("watch", filed.text).let { id -> "Watchlist" to suspend { remove(id); Unit } }
            is Filed.Read -> addTitle("book", filed.text).let { id -> "Reading" to suspend { remove(id); Unit } }
            is Filed.Buy -> "Shopping" to line(page("shopping", "Shopping", "shopping-bag"))
            is Filed.Gift -> {
                page("gifts", "Gift ideas", "gift")
                val group = addName("gifts", filed.name)
                val id = addUnder("gifts", group, filed.text)
                "Gift ideas, ${filed.name}" to suspend {
                    update("gifts-list") { o -> Edits.list(o, "groups").forEach { g -> Edits.put(g, "lines", Edits.list(g, "lines").filter { it.str("id") != id }) } }
                }
            }
            is Filed.Pack -> packingPage()?.let { (page, tab) -> "Packing" to line(dao.get(page)!!, tab) }
            is Filed.Note -> {
                val id = addBlock(page("notes", "Notes", "file-text").id, JSONObject().put("type", "text").put("text", filed.text))
                "Notes" to suspend { remove(id); Unit }
            }
            else -> null
        }
    }

    /** Writes one item as changed here. Returns what it replaced, for undo. */
    private suspend fun write(id: String, change: (Item) -> Item?): Item? {
        val before = lock.withLock {
            val item = dao.get(id) ?: return@withLock null
            val next = change(item) ?: return@withLock null
            dao.put(next.copy(updatedAt = System.currentTimeMillis(), dirty = true))
            item
        }
        if (before != null) changed()
        return before
    }

    suspend fun saveReminder(id: String?, title: String, rem: Rem) {
        lock.withLock {
            val key = id ?: "reminder-${UUID.randomUUID()}"
            val old = dao.get(key)
            app.getSharedPreferences("undo", Context.MODE_PRIVATE).edit().remove(key).apply()
            // A new time is a new ring, even if it lands on one already sounded.
            if (old != null && Rem.of(old)?.let { it.at != rem.at || it.snoozed != rem.snoozed } == true) {
                Ringing.prefs(app).edit().remove("rung:$key").apply()
            }
            val kept = rem.copy(lastDone = old?.let { Rem.of(it)?.lastDone } ?: 0)
            val body = old?.json() ?: JSONObject()
            kept.toJson().let { n -> n.keys().forEach { body.put(it, n.get(it)) } }
            dao.put((old ?: Item(key, "reminder")).copy(title = title, body = body.toString(), deleted = false, updatedAt = System.currentTimeMillis(), dirty = true))
        }
        changed()
    }

    private fun undo() = app.getSharedPreferences("undo", Context.MODE_PRIVATE)

    private fun done(item: Item): Item? {
        val rem = Rem.of(item)?.takeIf { it.doneAt == 0L } ?: return null
        undo().edit().putString(item.id, item.body).apply()
        val body = item.json()
        Times.finish(rem, System.currentTimeMillis(), ZoneId.systemDefault()).toJson().let { n -> n.keys().forEach { body.put(it, n.get(it)) } }
        return item.copy(body = body.toString())
    }

    suspend fun finish(id: String): Item? {
        val before = write(id) { done(it) } ?: return null
        if (Rem.of(before)?.pills == true) {
            val ids = Pills.pills(dao.all()).map { it.id }
            val day = Pills.doseId(LocalDate.now())
            val old = dao.get(day)?.takeIf { !it.deleted }?.body ?: "{}"
            if (ids.isNotEmpty()) {
                undo().edit().putString("dose:$id", old).apply()
                update(day, Item(day, "dose")) { Pills.fill(it, ids, System.currentTimeMillis()) }
            }
        }
        return before
    }

    /** Takes back the last [finish]. */
    suspend fun unfinish(id: String) {
        val body = undo().getString(id, null) ?: return
        write(id) { it.copy(body = body) }
        undo().getString("dose:$id", null)?.let { old ->
            write(Pills.doseId(LocalDate.now())) { it.copy(body = old) }
            undo().edit().remove("dose:$id").apply()
        }
    }

    /** One pill, or with "" all of them. The day's pill reminder follows. */
    suspend fun take(pill: String) {
        val today = LocalDate.now()
        val now = System.currentTimeMillis()
        val day = Pills.doseId(today)
        val ids = Pills.pills(dao.all()).map { it.id }
        update(day, Item(day, "dose")) { if (pill.isEmpty()) Pills.fill(it, ids, now) else Pills.toggle(it, pill, now) }
        val all = dao.all()
        if (Pills.allTaken(all, today)) {
            Pills.due(all, today, ZoneId.systemDefault()).forEach { r ->
                write(r.id) { done(it) }
                undo().edit().putString("by-pills:${r.id}", today.toString()).apply()
            }
        } else {
            // Unticked again: a reminder that the pills finished today comes back.
            undo().all.filter { it.key.startsWith("by-pills:") && it.value == today.toString() }.keys.forEach { key ->
                val id = key.removePrefix("by-pills:")
                undo().getString(id, null)?.let { old -> write(id) { it.copy(body = old) } }
                undo().edit().remove(key).apply()
            }
        }
    }

    suspend fun snooze(id: String, until: Long) {
        write(id) { item -> Rem.of(item)?.let { item.copy(body = it.copy(snoozed = until, doneAt = 0).toJson().toString()) } }
    }

    suspend fun restore(item: Item) {
        write(item.id) { item.copy(deleted = false) }
    }

    suspend fun arrive(id: String) {
        write(id) { item -> item.copy(body = item.json().put("arrived", System.currentTimeMillis()).toString()) }
    }

    /** Everything on the device: items.json plus the files. */
    suspend fun export(to: Uri) = withContext(Dispatchers.IO) {
        val json = JSONObject().put("items", JSONArray().apply {
            dao.all().filter { !it.deleted }.forEach { put(Logic.toJson(it)) }
        })
        ZipOutputStream(app.contentResolver.openOutputStream(to, "wt")!!).use { zip ->
            zip.putNextEntry(ZipEntry("items.json"))
            zip.write(json.toString(2).toByteArray())
            zip.closeEntry()
            dir.listFiles().orEmpty().filter { it.isFile }.forEach { f ->
                zip.putNextEntry(ZipEntry("files/${f.name}"))
                f.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    companion object {
        /** Guards read-modify-write between the screens and sync. */
        val lock = Mutex()
    }
}
