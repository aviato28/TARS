package com.vesper28.gargantua.data

import com.vesper28.gargantua.sync.SyncState
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** [days] is 1 (Monday) to 7, used weekly. [dom] keeps the day of the month across short months. */
data class Repeat(val every: String, val days: List<Int> = emptyList(), val dom: Int = 0)

data class Rem(
    val at: Long,
    val zone: String,
    val repeat: Repeat? = null,
    val ring: String = "alert",
    val wait: Boolean = true,
    val snoozed: Long = 0,
    val doneAt: Long = 0,
    val note: String = "",
    val lastDone: Long = 0,
) {
    val keeps get() = ring == "ring"

    fun toJson(): JSONObject {
        val o = JSONObject().put("at", at).put("zone", zone).put("ring", ring).put("wait", wait)
            .put("snoozed", snoozed).put("done_at", doneAt).put("note", note)
        o.put("repeat", repeat?.let { r ->
            JSONObject().put("every", r.every).put("days", JSONArray(r.days)).apply { if (r.dom > 0) put("dom", r.dom) }
        } ?: JSONObject.NULL)
        if (lastDone > 0) o.put("last_done", lastDone)
        return o
    }

    companion object {
        fun of(i: Item): Rem? {
            val o = i.json()
            if (i.kind != "reminder" || o.optLong("at") <= 0) return null
            val r = o.optJSONObject("repeat")?.takeIf { it.str("every") in listOf("day", "week", "month", "year") }?.let { r ->
                val days = r.optJSONArray("days")
                Repeat(r.str("every"), (0 until (days?.length() ?: 0)).map { days!!.optInt(it) }.filter { it in 1..7 }, r.optInt("dom"))
            }
            return Rem(
                o.optLong("at"), o.str("zone"), r, o.str("ring").ifEmpty { "alert" }, o.optBoolean("wait", true),
                o.optLong("snoozed"), o.optLong("done_at"), o.str("note"), o.optLong("last_done"),
            )
        }
    }
}

data class Duty(val start: Long, val end: Long, val type: String) {
    companion object {
        fun of(items: List<Item>): List<Duty> = items.filter { it.kind == "duty" && !it.deleted }.map {
            val o = it.json()
            Duty(o.optLong("start"), o.optLong("end"), o.str("type"))
        }.filter { it.end > it.start }.sortedBy { it.start }
    }
}

/** Sleep hours, in minutes after midnight. */
data class Sleep(val from: Int = 0, val to: Int = 7 * 60)

const val MINUTE = 60_000L

object Times {
    fun local(t: Long, zone: ZoneId): LocalDateTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(t), zone)
    fun millis(t: LocalDateTime, zone: ZoneId): Long = t.atZone(zone).toInstant().toEpochMilli()

    private fun zoneOf(rem: Rem, fallback: ZoneId) = runCatching { ZoneId.of(rem.zone) }.getOrDefault(fallback)

    /** A one-off is a fixed moment; a repeat keeps its wall-clock time wherever the phone is. */
    private fun base(rem: Rem, zone: ZoneId): LocalDateTime = local(rem.at, zoneOf(rem, zone))

    fun atMillis(rem: Rem, zone: ZoneId): Long = if (rem.repeat == null) rem.at else millis(base(rem, zone), zone)

    /** The first date of the repeat strictly after [date]. */
    private fun nextDate(r: Repeat, date: LocalDate): LocalDate = when (r.every) {
        "day" -> date.plusDays(1)
        "week" -> (1L..7L).map { date.plusDays(it) }.firstOrNull { it.dayOfWeek.value in r.days } ?: date.plusWeeks(1)
        else -> {
            val n = if (r.every == "year") date.plusYears(1) else date.plusMonths(1)
            n.withDayOfMonth(minOf(if (r.dom > 0) r.dom else date.dayOfMonth, n.lengthOfMonth()))
        }
    }

    /** The first occurrence after [after]. */
    fun next(rem: Rem, after: Long, zone: ZoneId): Long {
        val r = rem.repeat ?: return rem.at
        var t = base(rem, zone)
        while (millis(t, zone) <= after) t = LocalDateTime.of(nextDate(r, t.toLocalDate()), t.toLocalTime())
        return millis(t, zone)
    }

    /**
     * The moment this reminder is (or was last) due: a snooze, else the latest occurrence reached,
     * else the first one. It also identifies a ring, so the same one never sounds twice.
     */
    fun target(rem: Rem, now: Long, zone: ZoneId): Long {
        if (rem.snoozed > 0) return rem.snoozed
        val r = rem.repeat ?: return rem.at
        var t = base(rem, zone)
        while (true) {
            val n = LocalDateTime.of(nextDate(r, t.toLocalDate()), t.toLocalTime())
            if (millis(n, zone) > now) return millis(t, zone)
            t = n
        }
    }

    /** When a ring due at [t] really sounds. */
    fun waited(t: Long, keeps: Boolean, wait: Boolean, duties: List<Duty>, sleep: Sleep, zone: ZoneId): Long {
        if (keeps || !wait) return t
        var at = t
        repeat(20) {
            val flight = duties.firstOrNull { it.type == "flight" && at >= it.start && at < it.end }
            if (flight != null) {
                at = flight.end + 30 * MINUTE
                return@repeat
            }
            val d = local(at, zone)
            val m = d.hour * 60 + d.minute
            val asleep = if (sleep.from <= sleep.to) m >= sleep.from && m < sleep.to else m >= sleep.from || m < sleep.to
            if (!asleep) return at
            var end = d.toLocalDate().atTime(sleep.to / 60, sleep.to % 60)
            if (!end.isAfter(d)) end = end.plusDays(1)
            at = millis(end, zone)
        }
        return at
    }

    /** A snooze was asked for by someone awake, so it never waits. */
    fun fireAt(rem: Rem, target: Long, duties: List<Duty>, sleep: Sleep, zone: ZoneId) =
        if (rem.snoozed > 0) target else waited(target, rem.keeps, rem.wait, duties, sleep, zone)

    data class Plan(val ringNow: Long?, val arm: Pair<Long, Long>?)

    /**
     * [rung] is the last target already sounded. [Plan.ringNow] is a target to sound at once;
     * [Plan.arm] is (target, time to wake).
     */
    fun plan(rem: Rem, rung: Long, now: Long, duties: List<Duty>, sleep: Sleep, zone: ZoneId): Plan {
        if (rem.doneAt > 0) return Plan(null, null)
        val target = target(rem, now, zone)
        var ringNow: Long? = null
        if (target != rung) {
            val fire = fireAt(rem, target, duties, sleep, zone)
            if (fire > now) return Plan(null, target to fire)
            ringNow = target
        }
        if (rem.repeat == null) return Plan(ringNow, null)
        val n = next(rem, maxOf(now, target), zone)
        return Plan(ringNow, n to waited(n, rem.keeps, rem.wait, duties, sleep, zone))
    }

    fun finish(rem: Rem, now: Long, zone: ZoneId): Rem =
        if (rem.repeat == null) rem.copy(doneAt = now, snoozed = 0)
        else rem.copy(at = next(rem, maxOf(now, atMillis(rem, zone)), zone), zone = zone.id, snoozed = 0, lastDone = now)

    /** End of the next flight duty plus 45 minutes. */
    fun afterLanding(duties: List<Duty>, now: Long): Long? =
        duties.filter { it.type == "flight" }.map { it.end + 45 * MINUTE }.filter { it > now }.minOrNull()

    data class Preset(val label: String, val at: Long)

    fun presets(now: Long, duties: List<Duty>, zone: ZoneId): List<Preset> {
        val d = local(now, zone)
        val today = d.toLocalDate()
        var hour = d.plusHours(1).truncatedTo(ChronoUnit.MINUTES)
        hour = hour.plusMinutes((5 - hour.minute % 5) % 5L)
        var saturday = today
        while (saturday.dayOfWeek != DayOfWeek.SATURDAY || !saturday.atTime(11, 0).isAfter(d)) saturday = saturday.plusDays(1)
        return listOfNotNull(
            Preset("In an hour", millis(hour, zone)),
            Preset("Tonight", millis(today.atTime(20, 0), zone)).takeIf { it.at > now },
            afterLanding(duties, now)?.let { Preset("After I land", it) },
            Preset("Tomorrow 11 AM", millis(today.plusDays(1).atTime(11, 0), zone)),
            Preset("Weekend", millis(saturday.atTime(11, 0), zone)),
        )
    }

    /** Days a duty touches, for the calendar dots. */
    fun dutyDays(duties: List<Duty>, zone: ZoneId): Set<LocalDate> = duties.flatMap { duty ->
        var d = local(duty.start, zone).toLocalDate()
        val last = local(duty.end - 1, zone).toLocalDate()
        buildList { while (!d.isAfter(last) && size < 31) { add(d); d = d.plusDays(1) } }
    }.toSet()

    fun clock(t: LocalTime, h24: Boolean): String = t.format(DateTimeFormatter.ofPattern(if (h24) "HH:mm" else "h:mm a", Locale.ENGLISH))
}

/** What was understood from a typed or spoken line. */
data class Heard(val title: String, val date: LocalDate?, val time: LocalTime?, val repeat: Repeat?, val at: Long?)

object Reader {
    private val weekdays = DayOfWeek.values().associateBy { it.name.lowercase() }
    private val day = "(?:" + weekdays.keys.joinToString("|") + ")"
    private fun re(p: String) = Regex("(?i)\\b(?:$p)(?![\\w:])")

    fun read(text: String, now: Long, zone: ZoneId): Heard {
        var rest = text.trim().replace(Regex("(?i)^remind me (?:to )?"), "")
        val d = Times.local(now, zone)
        var date: LocalDate? = null
        var time: LocalTime? = null
        var repeat: Repeat? = null
        fun take(p: String): MatchResult? = re(p).find(rest)?.also { rest = rest.removeRange(it.range) }

        take("in (\\d{1,3}|an|a) ?(minutes?|mins?|hours?|hrs?|days?)")?.let {
            val n = it.groupValues[1].toLongOrNull() ?: 1
            val unit = it.groupValues[2].lowercase()
            val t = when (unit[0]) {
                'm' -> d.plusMinutes(n)
                'h' -> d.plusHours(n)
                else -> d.plusDays(n)
            }.truncatedTo(ChronoUnit.MINUTES)
            date = t.toLocalDate()
            if (unit[0] != 'd') time = t.toLocalTime()
        }
        take("every (day|week|month|year)|(daily|weekly|monthly|yearly)")?.let {
            val w = (it.groupValues[1] + it.groupValues[2]).lowercase()
            repeat = Repeat(if (w == "daily") "day" else w.removeSuffix("ly"))
        }
        take("every ($day)")?.let {
            val w = weekdays.getValue(it.groupValues[1].lowercase())
            repeat = Repeat("week", listOf(w.value))
            var x = d.toLocalDate()
            while (x.dayOfWeek != w) x = x.plusDays(1)
            date = x
        }
        var evening = false
        take("today|tonight|tomorrow")?.let {
            when (it.value.lowercase()) {
                "today" -> date = d.toLocalDate()
                "tomorrow" -> date = d.toLocalDate().plusDays(1)
                else -> { date = d.toLocalDate(); evening = true }
            }
        }
        take("(?:on |next )?($day)")?.let {
            var x = d.toLocalDate().plusDays(1)
            while (x.dayOfWeek != weekdays.getValue(it.groupValues[1].lowercase())) x = x.plusDays(1)
            date = x
        }
        val clock = take("(?:at )?(\\d{1,2})(?:[:.](\\d{2}))? ?([ap])\\.?m\\.?") ?: take("at (\\d{1,2})(?:[:.](\\d{2}))?()")
        if (clock != null) {
            var h = clock.groupValues[1].toInt()
            val m = clock.groupValues[2].toIntOrNull() ?: 0
            val half = clock.groupValues[3].lowercase()
            if (h <= 23 && m <= 59 && (half.isEmpty() || h in 1..12)) {
                if (half == "p") h = h % 12 + 12
                else if (half == "a") h %= 12
                else if (h in 1..12) {
                    val pm = h % 12 + 12
                    h = when {
                        evening -> pm
                        // Today: whichever of the two comes next. Another day: 1 to 6 means the afternoon.
                        date == null || date == d.toLocalDate() ->
                            if (LocalTime.of(h % 12, m).isAfter(d.toLocalTime())) h % 12 else if (LocalTime.of(pm, m).isAfter(d.toLocalTime())) pm else h
                        h <= 6 || h == 12 -> pm
                        else -> h
                    }
                }
                time = LocalTime.of(h, m)
            } else rest = text
        }
        if (evening && time == null) time = LocalTime.of(20, 0)

        var at: Long? = null
        val t = time
        if (t != null) {
            var on = date ?: d.toLocalDate()
            if ((date == null || (repeat != null && on == d.toLocalDate())) && !on.atTime(t).isAfter(d)) {
                on = on.plusDays(if (repeat?.every == "week") 7 else 1)
            }
            date = on
            at = Times.millis(on.atTime(t), zone)
        }
        repeat?.let { r ->
            if (r.every == "month" || r.every == "year") repeat = r.copy(dom = (date ?: d.toLocalDate()).dayOfMonth)
        }
        val title = rest.replace(Regex("\\s+"), " ").trim(' ', ',', '.', '-')
            .replace(Regex("(?i)\\s+(at|on|by)$"), "").replaceFirstChar { it.uppercase() }
        return Heard(title, date, time, repeat, at)
    }
}

/** The stage-3 alert fires once per parcel. [alerted] holds the ids already told. */
fun newlyOut(items: List<Item>, alerted: Set<String>): List<Item> = items.filter {
    it.kind == "parcel" && !it.deleted && it.id !in alerted && it.json().optInt("stage") == 3 && it.json().optLong("arrived") == 0L
}

/** The pairing card shows while the server has given a code but not yet approved this device. */
fun showPairing(s: SyncState) = !s.approved && s.code.isNotEmpty()
