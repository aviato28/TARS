package com.vesper28.gargantua

import com.vesper28.gargantua.data.Item
import com.vesper28.gargantua.data.Logic
import com.vesper28.gargantua.data.objects
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.time.LocalDate

class LogicTest {
    private fun item(updated: Long, title: String, dirty: Boolean = false) =
        Item("a", "page", title = title, updatedAt = updated, dirty = dirty)

    private fun ticks(updated: Long, vararg lines: Triple<String, Boolean, Long>, dirty: Boolean = false) = Item(
        "t", "block", updatedAt = updated, dirty = dirty,
        body = """{"type":"ticks","lines":[${lines.joinToString { """{"id":"${it.first}","done":${it.second},"at":${it.third}}""" }}]}""",
    )

    private fun done(i: Item) = i.json().getJSONArray("lines").objects().associate { it.getString("id") to it.getBoolean("done") }

    @Test fun lastWriteWins() {
        assertEquals("new", Logic.merge(item(1, "old"), item(2, "new")).title)
        assertEquals("local", Logic.merge(item(5, "local", true), item(2, "stale")).title)
        assertTrue(Logic.merge(item(5, "local", true), item(2, "stale")).dirty)
        assertFalse(Logic.merge(item(1, "old", true), item(2, "new")).dirty)
        assertEquals("first", Logic.merge(null, item(2, "first")).title)
    }

    @Test fun ticksMergePerLine() {
        val local = ticks(10, Triple("p", true, 10), Triple("c", false, 0), dirty = true)
        val remote = ticks(20, Triple("p", false, 0), Triple("c", true, 20))
        val m = Logic.merge(local, remote)
        assertEquals(mapOf("p" to true, "c" to true), done(m))
        assertTrue("our tick still has to reach the server", m.dirty)
        assertFalse(Logic.merge(local, ticks(30, Triple("p", true, 10), Triple("c", false, 0))).dirty)
    }

    @Test fun togglingALine() {
        val once = Logic.toggle(ticks(0, Triple("p", false, 0)), "p", 99)
        assertEquals(true, done(once)["p"])
        assertTrue(once.dirty)
        assertEquals(99, once.updatedAt)
        assertEquals(false, done(Logic.toggle(once, "p", 100))["p"])
    }

    @Test fun versions() {
        assertTrue(Logic.isNewer("0.2.0", "0.1.9"))
        assertTrue(Logic.isNewer("1.0", "0.9.9"))
        assertFalse(Logic.isNewer("0.2.0", "0.2.0"))
        assertFalse(Logic.isNewer("0.1.0", "0.2.0"))
    }

    @Test fun seedImports() {
        val items = Logic.parseSeed(File("src/main/assets/seed.json").readText())
        assertTrue(items.all { it.id.startsWith("seed-") && it.updatedAt == 0L })
        assertEquals(items.size, items.map { it.id }.toSet().size)
        val pages = items.filter { it.kind == "page" }
        assertEquals(8, pages.size)
        assertTrue(items.filter { it.kind == "block" }.all { b -> pages.any { it.id == b.parent } })
        assertTrue(items.none { it.kind == "journal" || it.kind == "coming" })
        items.flatMap { Logic.filesOf(it) }.forEach { assertTrue(it, File("src/main/assets/files/$it").exists()) }
    }

    @Test fun seedSkipsBrokenEntries() {
        assertEquals(1, Logic.parseSeed("""{"items":[{"kind":"page"},5,{"id":"x","kind":"future-kind"}]}""").size)
    }

    @Test fun comingUp() {
        val today = LocalDate.of(2030, 3, 7)
        fun c(id: String, date: String) = Item(id, "coming", title = id, body = """{"date":"$date"}""")
        val out = Logic.coming(listOf(c("far", "2030-04-01"), c("past", "2030-03-01"), c("soon", "2030-03-09"), c("now", "2030-03-07")), today)
        assertEquals(listOf("Today", "Sat", "25"), out.map { it.big })
        assertEquals("days", out[2].unit)
    }

    @Test fun fileNamesCannotEscape() {
        assertFalse(Logic.isSafeName("../x"))
        assertFalse(Logic.isSafeName(".."))
        assertTrue(Logic.isSafeName("a b.pdf"))
    }
}
