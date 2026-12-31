package com.vesper28.gargantua.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * One generic row for everything: page, block, journal, habit, today, headline, coming, drop, later reminder.
 * Unknown kinds and block types are kept and skipped on screen, never a crash.
 */
@Entity(tableName = "items")
data class Item(
    @PrimaryKey val id: String,
    val kind: String,
    val parent: String = "",
    val ord: Int = 0,
    val title: String = "",
    val body: String = "{}",
    val updatedAt: Long = 0,
    val deleted: Boolean = false,
    /** Changed on this device and not yet accepted by the server. */
    val dirty: Boolean = false,
) {
    fun json(): JSONObject = runCatching { JSONObject(body) }.getOrDefault(JSONObject())
}

fun JSONObject.str(key: String): String = if (isNull(key)) "" else optString(key, "")

fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

object Logic {
    private fun isTicks(i: Item) = i.kind == "block" && i.json().str("type") == "ticks"

    /**
     * What to store when [remote] arrives from the server, given the [local] row.
     * Last write wins per item; tick lists merge line by line (each line carries its own "at").
     */
    fun merge(local: Item?, remote: Item): Item {
        if (local == null) return remote.copy(dirty = false)
        if (!remote.deleted && !local.deleted && isTicks(local) && isTicks(remote)) {
            val newer = if (remote.updatedAt >= local.updatedAt) remote else local
            val older = if (newer === remote) local else remote
            val olderLines = older.json().optJSONArray("lines").objects().associateBy { it.str("id") }
            val body = newer.json()
            val lines = JSONArray()
            body.optJSONArray("lines").objects().forEach { line ->
                val other = olderLines[line.str("id")]
                if (other != null && other.optLong("at") > line.optLong("at")) {
                    line.put("done", other.optBoolean("done")).put("at", other.optLong("at"))
                }
                lines.put(line)
            }
            body.put("lines", lines)
            // Still to be pushed if the server does not yet have every tick we hold.
            val remoteDone = remote.json().optJSONArray("lines").objects()
                .associate { it.str("id") to it.optBoolean("done") }
            val differs = lines.objects().any { remoteDone[it.str("id")] != it.optBoolean("done") }
            return newer.copy(body = body.toString(), dirty = local.dirty && differs)
        }
        return if (remote.updatedAt >= local.updatedAt) remote.copy(dirty = false) else local
    }

    fun toggle(block: Item, lineId: String, now: Long): Item {
        val body = block.json()
        body.optJSONArray("lines").objects().filter { it.str("id") == lineId }.forEach {
            it.put("done", !it.optBoolean("done")).put("at", now)
        }
        return block.copy(body = body.toString(), updatedAt = now, dirty = true)
    }

    fun fromJson(o: JSONObject): Item? {
        val id = o.str("id")
        val kind = o.str("kind")
        if (id.isEmpty() || kind.isEmpty()) return null
        val body = o.opt("body")
        return Item(
            id = id, kind = kind, parent = o.str("parent"), ord = o.optInt("ord"), title = o.str("title"),
            body = when (body) {
                is JSONObject -> body.toString()
                is String -> body
                else -> "{}"
            },
            updatedAt = o.optLong("updated_at"), deleted = o.optInt("deleted") == 1 || o.optBoolean("deleted"),
        )
    }

    fun toJson(i: Item): JSONObject = JSONObject()
        .put("id", i.id).put("kind", i.kind).put("parent", i.parent).put("ord", i.ord).put("title", i.title)
        .put("body", i.body).put("updated_at", i.updatedAt).put("deleted", if (i.deleted) 1 else 0)

    /** seed.json is {"items": [...]}; bad entries are skipped. */
    fun parseSeed(text: String): List<Item> =
        JSONObject(text).optJSONArray("items").objects().mapNotNull { fromJson(it) }

    /** Every file name an item points at, so it can be fetched ahead of time. */
    fun filesOf(i: Item): List<String> {
        val b = i.json()
        val many = b.optJSONArray("files").objects().map { it.str("name") }
        return (many + b.str("file") + b.str("hero_file")).filter { isSafeName(it) }
    }

    /** File names come from the server or other apps: no paths. */
    fun isSafeName(name: String) = name.isNotBlank() && name != "." && name != ".." &&
        name.none { it == '/' || it == '\\' || it == '\u0000' }

    /** True if [remote] ("X.Y.Z") is newer than [current]. */
    fun isNewer(remote: String, current: String): Boolean {
        val r = remote.split(".").map { it.toIntOrNull() ?: 0 }
        val c = current.split(".").map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(r.size, c.size)) {
            val rv = r.getOrElse(i) { 0 }
            val cv = c.getOrElse(i) { 0 }
            if (rv != cv) return rv > cv
        }
        return false
    }

    data class Coming(val big: String, val unit: String, val name: String, val date: LocalDate)

    /** The next three dated entries: a weekday inside a week, otherwise a day count. */
    fun coming(items: List<Item>, today: LocalDate): List<Coming> = items
        .filter { it.kind == "coming" && !it.deleted }
        .mapNotNull { i -> runCatching { LocalDate.parse(i.json().str("date")) }.getOrNull()?.let { i to it } }
        .filter { !it.second.isBefore(today) }
        .sortedBy { it.second }
        .take(3)
        .map { (i, d) ->
            val days = ChronoUnit.DAYS.between(today, d)
            when {
                days == 0L -> Coming("Today", "", i.title, d)
                days < 7 -> Coming(d.format(DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH)), "", i.title, d)
                else -> Coming(days.toString(), "days", i.title, d)
            }
        }

    /** The headline, unless its "until" date has passed. */
    fun headline(items: List<Item>, today: LocalDate): String {
        val h = items.filter { it.kind == "headline" && !it.deleted }.maxByOrNull { it.updatedAt }
        val until = h?.json()?.str("until").orEmpty()
        val expired = until.isNotEmpty() && runCatching { LocalDate.parse(until).isBefore(today) }.getOrDefault(false)
        return if (h == null || expired || h.title.isBlank()) "Nothing pressing" else h.title
    }

    /** All readable text of a page and its blocks, for offline search. */
    fun searchText(page: Item, all: List<Item>): String {
        val out = StringBuilder()
        fun walk(v: Any?) {
            when (v) {
                is JSONObject -> v.keys().forEach { k -> if (k !in setOf("id", "type", "icon", "file")) walk(v.opt(k)) }
                is JSONArray -> (0 until v.length()).forEach { walk(v.opt(it)) }
                is String -> out.append(v).append(' ')
            }
        }
        (listOf(page) + all.filter { it.parent == page.id && !it.deleted }).forEach {
            out.append(it.title).append(' ')
            walk(it.json())
        }
        return out.toString().lowercase()
    }
}
