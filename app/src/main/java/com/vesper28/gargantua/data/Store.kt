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

    private suspend fun addDrop(title: String, type: String, text: String, files: List<Pair<String, String>>, about: String) {
        val now = System.currentTimeMillis()
        val body = JSONObject().put("type", type).put("text", text)
        if (about.isNotEmpty()) body.put("about", about)
        body.put("files", JSONArray().apply {
            files.forEach { (name, mime) -> put(JSONObject().put("name", name).put("mime", mime)) }
        })
        dao.put(Item("drop-${UUID.randomUUID()}", "drop", title = title, body = body.toString(), updatedAt = now, dirty = true))
    }

    suspend fun dropText(text: String, about: String = "") {
        val t = text.trim()
        if (t.isEmpty()) return
        val link = Regex("^https?://\\S+$").matches(t)
        addDrop(t.lineSequence().first().take(80), if (link) "link" else "text", t, emptyList(), about)
        changed()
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
