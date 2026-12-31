package com.vesper28.gargantua.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** Where a typed line belongs, read from its first words. */
sealed class Filed(val text: String) {
    class Watch(text: String) : Filed(text)
    class Read(text: String) : Filed(text)
    class Buy(text: String) : Filed(text)
    class Gift(text: String, val name: String) : Filed(text)
    class Pack(text: String) : Filed(text)
    class Remind(text: String) : Filed(text)
    class Note(text: String) : Filed(text)
    class Unsure(text: String) : Filed(text)
}

object Filing {
    private fun re(p: String) = Regex("(?is)^\\s*(?:$p)\\s*$")
    private fun String.tidy() = trim().trimEnd('.', '!').trim().replaceFirstChar { it.uppercase() }

    fun read(line: String): Filed {
        val s = line.trim()
        fun m(p: String) = re(p).find(s)?.groupValues?.drop(1)
        if (s.contains('\n') || s.contains("://")) return Filed.Unsure(s)
        m("remind me\\b(.+)")?.let { return Filed.Remind(s) }
        m("(?:add|put) (.+?) (?:to|on|in) (?:my |the )?(?:watch ?list|watching list|to[- ]watch(?: list)?)\\.?")?.let { return Filed.Watch(it[0].tidy()) }
        m("(?:add|put) (.+?) (?:to|on|in) (?:my |the )?(?:reading(?: list)?|to[- ]read(?: list)?)\\.?")?.let { return Filed.Read(it[0].tidy()) }
        m("(?:add|put) (.+?) (?:to|on|in) (?:my |the )?shopping(?: list)?\\.?")?.let { return Filed.Buy(it[0].tidy()) }
        m("watch[ :]+(.+)")?.let { return Filed.Watch(it[0].tidy()) }
        m("read[ :]+(.+)")?.let { return Filed.Read(it[0].tidy()) }
        m("buy[ :]+(.+)")?.let { return Filed.Buy(it[0].tidy()) }
        m("pack[ :]+(.+)")?.let { return Filed.Pack(it[0].tidy()) }
        m("note[ :]+(.+)")?.let { return Filed.Note(it[0].tidy()) }
        m("gift(?: idea)?[ :]+(.+) for ([\\p{L}'-]+)\\.?")?.let { return Filed.Gift(it[0].tidy(), it[1].tidy()) }
        // A name has a capital and isn't a pronoun.
        Regex("^(\\p{Lu}[\\p{L}'-]*) would (?:like|love) (.+)$").find(s)?.let {
            val (name, what) = it.destructured
            if (name.lowercase() !in setOf("i", "we", "it", "he", "she", "they", "you", "that", "this", "who")) return Filed.Gift(what.tidy(), name)
        }
        return Filed.Unsure(s)
    }
}

object Pills {
    fun doseId(day: LocalDate) = "dose-$day"

    fun pills(items: List<Item>) = items.filter { it.kind == "pill" && !it.deleted }.sortedWith(compareBy({ it.ord }, { it.id }))

    fun taken(items: List<Item>, day: LocalDate): Set<String> =
        items.firstOrNull { it.id == doseId(day) && !it.deleted }?.json()?.optJSONObject("taken")?.keys()?.asSequence()?.toSet().orEmpty()

    /** Adds [ids] to a dose body, keeping the times already there. */
    fun fill(body: JSONObject, ids: List<String>, now: Long): JSONObject {
        val t = body.optJSONObject("taken") ?: JSONObject()
        ids.forEach { if (!t.has(it)) t.put(it, now) }
        return body.put("taken", t)
    }

    fun toggle(body: JSONObject, id: String, now: Long): JSONObject {
        val t = body.optJSONObject("taken") ?: JSONObject()
        if (t.has(id)) t.remove(id) else t.put(id, now)
        return body.put("taken", t)
    }

    fun allTaken(items: List<Item>, day: LocalDate) =
        pills(items).let { p -> p.isNotEmpty() && taken(items, day).containsAll(p.map { it.id }) }

    enum class Day { Full, Some, Missed, Open }

    /** The first day anything was ever logged. */
    fun first(items: List<Item>): LocalDate? = items.filter { it.kind == "dose" && !it.deleted && (it.json().optJSONObject("taken")?.length() ?: 0) > 0 }
        .mapNotNull { runCatching { LocalDate.parse(it.id.removePrefix("dose-")) }.getOrNull() }.minOrNull()

    fun state(items: List<Item>, day: LocalDate, today: LocalDate, first: LocalDate? = first(items)): Day {
        val n = taken(items, day).size
        return when {
            n > 0 && taken(items, day).containsAll(pills(items).map { it.id }) -> Day.Full
            n > 0 -> Day.Some
            first != null && day.isAfter(first) && day.isBefore(today) -> Day.Missed
            else -> Day.Open
        }
    }

    fun missed(items: List<Item>, month: YearMonth, today: LocalDate): Int {
        val first = first(items)
        return (1..month.lengthOfMonth()).count { state(items, month.atDay(it), today, first) == Day.Missed }
    }

    /** Open pill reminders that today's pills answer: due today or earlier. */
    fun due(items: List<Item>, today: LocalDate, zone: ZoneId): List<Item> = items.filter { i ->
        val r = Rem.of(i)
        !i.deleted && r != null && r.pills && r.doneAt == 0L &&
            !Times.local(if (r.snoozed > 0) r.snoozed else Times.atMillis(r, zone), zone).toLocalDate().isAfter(today)
    }
}

/** Edits to a block body. Fields this version doesn't know stay where they are. */
object Edits {
    fun list(o: JSONObject, key: String): List<JSONObject> = o.optJSONArray(key).objects()

    fun put(o: JSONObject, key: String, rows: List<JSONObject>): JSONObject = o.put(key, JSONArray().apply { rows.forEach { put(it) } })

    fun addLine(o: JSONObject, id: String, text: String, now: Long): JSONObject =
        put(o, "lines", list(o, "lines") + JSONObject().put("id", id).put("text", text).put("done", false).put("at", now))

    fun change(o: JSONObject, key: String, index: Int, fields: Map<String, Any>): JSONObject {
        o.optJSONArray(key)?.optJSONObject(index)?.let { row -> fields.forEach { (k, v) -> row.put(k, v) } }
        return o
    }

    fun drop(o: JSONObject, key: String, index: Int): JSONObject = put(o, key, list(o, key).filterIndexed { i, _ -> i != index })

    fun move(o: JSONObject, key: String, from: Int, to: Int): JSONObject {
        val rows = list(o, key).toMutableList()
        if (from in rows.indices && to in rows.indices) rows.add(to, rows.removeAt(from))
        return put(o, key, rows)
    }

    /** Every tickable line of a tick list or of the named lists. */
    fun lines(body: JSONObject): List<JSONObject> = list(body, "lines") + list(body, "groups").flatMap { list(it, "lines") }
}

/** One scan of a parcel. */
data class Scan(val at: Long, val time: String, val place: String, val text: String)

fun scans(i: Item): List<Scan> = i.json().optJSONArray("events").objects().map { Scan(it.optLong("at"), it.str("when"), it.str("place"), it.str("text")) }

private val trouble = Regex("(?i)delay|failed|unsuccessful|undelivered|not delivered|could not|attempted")

/** Parcel alerts not yet told, as (key, title, parcel). Each key is told once. */
fun parcelAlerts(items: List<Item>, told: Set<String>): List<Triple<String, String, Item>> = items
    .filter { it.kind == "parcel" && !it.deleted && it.json().optLong("arrived") == 0L }
    .mapNotNull { p ->
        val stage = p.json().optInt("stage")
        val latest = scans(p).firstOrNull()?.text ?: p.json().str("status")
        val (key, title) = when {
            stage == 4 -> "delivered:${p.id}" to "Delivered"
            trouble.containsMatchIn(latest) -> "trouble:${p.id}" to "Delivery held up"
            stage == 3 -> p.id to "Out for delivery"
            else -> return@mapNotNull null
        }
        Triple(key, title, p).takeIf { key !in told }
    }

/** The two poster walls. */
data class Wall(val kind: String, val page: String, val title: String, val tabs: List<String>)

val Walls = listOf(
    Wall("watch", "watchlist", "Watchlist", listOf("To watch", "Watching", "Seen")),
    Wall("book", "reading", "Reading", listOf("To read", "Reading", "Read")),
)
val States = listOf("todo", "now", "done")

fun wallOf(pageId: String) = Walls.firstOrNull { pageId == it.page || pageId == "seed-${it.page}" }
