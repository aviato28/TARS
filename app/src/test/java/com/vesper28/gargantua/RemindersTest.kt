package com.vesper28.gargantua

import com.vesper28.gargantua.data.*
import com.vesper28.gargantua.sync.SyncState
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

class RemindersTest {
    private val zone = ZoneId.of("Europe/Paris")
    private fun t(s: String) = Times.millis(LocalDateTime.parse(s), zone)

    // A Thursday afternoon.
    private val now = t("2026-03-12T16:20")
    private fun read(s: String) = Reader.read(s, now, zone)
    private fun rem(at: String, repeat: Repeat? = null) = Rem(t(at), zone.id, repeat)

    @Test fun readsTimes() {
        assertEquals(t("2026-03-13T11:00"), read("call the shop tomorrow at 11 am").at)
        assertEquals("Call the shop", read("remind me to call the shop tomorrow at 11 am").title)
        assertEquals(t("2026-03-12T17:00"), read("tea at 5").at)
        assertEquals(t("2026-03-12T17:30"), read("tea 5:30 pm").at)
        assertEquals(t("2026-03-12T16:40"), read("stretch in 20 min").at)
        assertEquals(t("2026-03-14T09:00"), read("run on saturday at 9am").at)
        assertEquals(t("2026-03-12T20:00"), read("bins tonight").at)
        val daily = read("water plants every day at 8am")
        assertEquals("day", daily.repeat?.every)
        assertEquals(t("2026-03-13T08:00"), daily.at)
        assertEquals(LocalTime.of(17, 0), read("tea tomorrow at 5").time)
        assertNull(read("buy milk").at)
        assertNull(read("buy milk tomorrow").time)
        assertEquals("Buy milk", read("buy milk tomorrow").title)
    }

    @Test fun repeats() {
        val weekly = rem("2026-03-12T09:00", Repeat("week", listOf(1, 4)))
        assertEquals(t("2026-03-16T09:00"), Times.finish(weekly, now, zone).at)
        val monthly = rem("2026-01-31T09:00", Repeat("month", dom = 31))
        val feb = Times.next(monthly, t("2026-01-31T09:00"), zone)
        assertEquals(t("2026-02-28T09:00"), feb)
        assertEquals(t("2026-03-31T09:00"), Times.next(monthly.copy(at = feb), feb, zone))
        // Same wall time across the clock change.
        assertEquals(t("2026-03-30T09:00"), Times.next(rem("2026-03-28T09:00", Repeat("day")), t("2026-03-29T10:00"), zone))
        val done = Times.finish(rem("2026-03-12T09:00", Repeat("day")), now, zone)
        assertEquals(t("2026-03-13T09:00"), done.at)
        assertEquals(now, done.lastDone)
        assertEquals(0, done.doneAt)
        val item = Item("r", "reminder", body = weekly.toJson().toString())
        assertEquals(weekly, Rem.of(item))
    }

    private val flight = Duty(t("2026-03-13T06:00"), t("2026-03-13T12:00"), "flight")

    @Test fun waiting() {
        fun wait(at: String, keeps: Boolean = false, on: Boolean = true, d: List<Duty> = listOf(flight)) =
            Times.waited(t(at), keeps, on, d, Sleep(), zone)
        assertEquals(t("2026-03-13T12:30"), wait("2026-03-13T09:00"))
        assertEquals(t("2026-03-14T07:00"), wait("2026-03-14T02:00"))
        assertEquals(t("2026-03-13T09:00"), wait("2026-03-13T09:00", keeps = true))
        assertEquals(t("2026-03-14T02:00"), wait("2026-03-14T02:00", on = false))
        assertEquals(t("2026-03-13T09:00"), wait("2026-03-13T09:00", d = listOf(flight.copy(type = "standby"))))
        assertEquals(t("2026-03-13T12:45"), Times.afterLanding(listOf(flight), now))
        assertNull(Times.afterLanding(emptyList(), now))
    }

    private fun plan(r: Rem, rung: Long, at: Long) = Times.plan(r, rung, at, emptyList(), Sleep(), zone)

    @Test fun neverRingsTwice() {
        val r = rem("2026-03-12T17:00")
        assertEquals(t("2026-03-12T17:00") to t("2026-03-12T17:00"), plan(r, 0, now).arm)
        val later = t("2026-03-12T18:00")
        assertEquals(r.at, plan(r, 0, later).ringNow) // missed: at once
        assertNull(plan(r, r.at, later).ringNow)
        assertNull(plan(r, r.at, later).arm)
        val snoozed = r.copy(snoozed = later + 10 * MINUTE)
        assertEquals(snoozed.snoozed, plan(snoozed, r.at, later).arm?.first)
        val daily = rem("2026-03-12T09:00", Repeat("day"))
        val first = plan(daily, 0, now)
        assertEquals(daily.at, first.ringNow)
        assertEquals(t("2026-03-13T09:00"), first.arm?.first)
        assertNull(plan(daily, daily.at, now).ringNow)
        assertEquals(t("2026-03-13T09:00"), plan(daily, daily.at, t("2026-03-13T09:00")).ringNow)
        assertNull(plan(r.copy(doneAt = now), 0, later).ringNow)
    }

    @Test fun parcelAlertsOnce() {
        fun p(stage: Int) = Item("p", "parcel", body = """{"stage":$stage}""")
        assertTrue(parcelAlerts(listOf(p(2)), emptySet()).isEmpty())
        assertEquals(1, parcelAlerts(listOf(p(3)), emptySet()).size)
        assertTrue(parcelAlerts(listOf(p(3)), setOf("p")).isEmpty())
    }

    @Test fun pairing() {
        assertFalse(showPairing(SyncState()))
        assertTrue(showPairing(SyncState(code = "ABCDEF")))
        assertFalse(showPairing(SyncState(code = "ABCDEF", approved = true)))
    }
}
