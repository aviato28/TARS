package com.vesper28.gargantua

import com.vesper28.gargantua.data.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class FeaturesTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2027, 1, 10)

    @Test fun dropsFileThemselves() {
        fun read(s: String) = Filing.read(s).let { it::class.simpleName to it.text }
        assertEquals("Watch" to "Blue comet", read("watch blue comet"))
        assertEquals("Watch" to "Blue comet", read("Add blue comet to my watchlist."))
        assertEquals("Watch" to "Blue comet", read("put blue comet on the watch list"))
        assertEquals("Read" to "The long road", read("read the long road"))
        assertEquals("Buy" to "Oat milk", read("buy oat milk"))
        assertEquals("Pack" to "Charger", read("pack charger"))
        assertEquals("Note" to "Door code changed", read("note door code changed"))
        assertEquals("Remind", read("remind me to call at 5").first)
        assertEquals("Sam", (Filing.read("gift a blue mug for Sam") as Filed.Gift).name)
        assertEquals("A kite", Filing.read("Sam would like a kite").text)
        listOf("I would like a nap", "watching the rain", "a gift for later", "bought stamps", "see https://example.com").forEach {
            assertEquals(it, "Unsure", read(it).first)
        }
    }

    private fun pill(id: String) = Item(id, "pill")
    private fun dose(day: LocalDate, vararg ids: String) =
        Item(Pills.doseId(day), "dose", body = Pills.fill(JSONObject(), ids.toList(), 1).toString())

    @Test fun missedOnlyOnceOverAndAfterTheFirstDose() {
        val items = listOf(pill("a"), pill("b"), dose(today.minusDays(3), "a", "b"), dose(today.minusDays(1), "a"))
        fun on(back: Long) = Pills.state(items, today.minusDays(back), today)
        assertEquals(Pills.Day.Open, on(4))
        assertEquals(Pills.Day.Full, on(3))
        assertEquals(Pills.Day.Missed, on(2))
        assertEquals(Pills.Day.Some, on(1))
        assertEquals(Pills.Day.Open, on(0))
        assertEquals(1, Pills.missed(items, java.time.YearMonth.from(today), today))
        assertFalse(Pills.allTaken(items, today.minusDays(1)))
        assertTrue(Pills.allTaken(items, today.minusDays(3)))
    }

    @Test fun pillsAnswerTheReminderDueToday() {
        fun rem(id: String, day: LocalDate, pills: Boolean) = Item(
            id, "reminder", body = Rem(Times.millis(day.atTime(LocalTime.of(9, 0)), zone), zone.id, pills = pills).toJson().toString(),
        )
        val items = listOf(rem("now", today, true), rem("later", today.plusDays(1), true), rem("other", today, false))
        assertEquals(listOf("now"), Pills.due(items, today, zone).map { it.id })
        assertTrue(Rem.of(items[0])!!.pills)
        // Filling keeps the time a pill was first taken.
        val body = Pills.fill(Pills.toggle(JSONObject(), "a", 5), listOf("a", "b"), 9)
        assertEquals(5, body.getJSONObject("taken").getLong("a"))
        assertEquals(9, body.getJSONObject("taken").getLong("b"))
    }

    @Test fun editsKeepUnknownFields() {
        val o = JSONObject("""{"type":"ticks","new":7,"lines":[{"id":"1","text":"a","x":1},{"id":"2","text":"b"}]}""")
        Edits.change(o, "lines", 0, mapOf("text" to "c"))
        Edits.move(o, "lines", 0, 1)
        Edits.addLine(o, "3", "d", 4)
        Edits.drop(o, "lines", 0)
        assertEquals(7, o.getInt("new"))
        assertEquals(listOf("c", "d"), Edits.list(o, "lines").map { it.getString("text") })
        assertEquals(1, Edits.list(o, "lines")[0].getInt("x"))
    }

    @Test fun namedListsMergeTicksPerLine() {
        fun block(updated: Long, done: Boolean, at: Long) = Item(
            "g", "block", updatedAt = updated,
            body = """{"type":"groups","groups":[{"id":"n","name":"N","lines":[{"id":"l","done":$done,"at":$at}]}]}""",
        )
        val merged = Logic.merge(block(1, true, 9), block(2, false, 3))
        assertTrue(Edits.lines(merged.json())[0].getBoolean("done"))
    }

    @Test fun parcelAlertsOnce() {
        fun parcel(stage: Int, latest: String) = Item("p", "parcel", body = """{"stage":$stage,"events":[{"text":"$latest"}]}""")
        val told = mutableSetOf<String>()
        fun tell(i: Item) = parcelAlerts(listOf(i), told).onEach { told += it.first }.map { it.second }
        assertEquals(listOf("Delivery held up"), tell(parcel(2, "Shipment delayed")))
        assertEquals(listOf("Out for delivery"), tell(parcel(3, "Out for delivery")))
        assertEquals(emptyList<String>(), tell(parcel(3, "Out for delivery")))
        assertEquals(listOf("Delivered"), tell(parcel(4, "Delivered")))
        assertEquals(emptyList<String>(), tell(parcel(4, "Delivered")))
    }
}
