package com.vesper28.gargantua.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.vesper28.gargantua.data.*
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** A reminder being made or changed in the sheet. */
data class Draft(
    val id: String? = null,
    val title: String = "",
    val at: Long,
    val repeat: Repeat? = null,
    val keeps: Boolean = false,
    val wait: Boolean = true,
    val note: String = "",
    val snoozed: Long = 0,
    /** What was understood from the typed line. */
    val heard: List<String> = emptyList(),
    val pills: Boolean = false,
    /** The dropped line this came from, cleared once saved. */
    val dropId: String = "",
) {
    fun rem(zone: ZoneId) = Rem(at, zone.id, repeat, if (keeps) "ring" else "alert", wait, snoozed, note = note, pills = pills)

    companion object {
        private val zone get() = ZoneId.systemDefault()

        fun of(item: Item): Draft? = Rem.of(item)?.let {
            Draft(item.id, item.title, Times.atMillis(it, zone), it.repeat, it.keeps, it.wait, it.note, it.snoozed, pills = it.pills)
        }

        fun from(text: String, now: Long, h24: Boolean): Draft {
            val h = Reader.read(text, now, zone)
            val today = Times.local(now, zone).toLocalDate()
            val at = h.at ?: h.date?.let { Times.millis(it.atTime(11, 0), zone) }
                ?: Times.millis(today.plusDays(1).atTime(11, 0), zone)
            val heard = listOfNotNull(
                h.date?.let { dayName(it, today) }, h.time?.let { Times.clock(it, h24) }, h.repeat?.let { repeatName(it) },
            )
            return Draft(title = h.title, at = at, repeat = h.repeat, heard = heard)
        }
    }
}

private fun LocalDate.text(pattern: String) = format(DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH))

private fun dayName(d: LocalDate, today: LocalDate) = when (d) {
    today -> "Today"
    today.plusDays(1) -> "Tomorrow"
    today.minusDays(1) -> "Yesterday"
    else -> d.text("EEE d MMM")
}

private val weekdayNames = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

fun repeatName(r: Repeat?) = when (r?.every) {
    null -> "Never"
    "day" -> "Every day"
    "week" -> if (r.days.isEmpty()) "Every week" else r.days.sorted().joinToString(", ") { weekdayNames[it - 1] }
    "month" -> "Every month"
    else -> "Every year"
}

/** One line of the list. */
data class Row_(val item: Item, val rem: Rem, val at: Long, val done: Boolean, val label: String)

/** Tabs: 0 Today, 1 Coming, 2 Repeating, 3 Done. Section name to its lines, in order. */
fun sections(items: List<Item>, tab: Int, now: Long, h24: Boolean, zone: ZoneId = ZoneId.systemDefault()): List<Pair<String, List<Row_>>> {
    val today = Times.local(now, zone).toLocalDate()
    fun dayOf(t: Long) = Times.local(t, zone).toLocalDate()
    fun clock(t: Long) = Times.clock(Times.local(t, zone).toLocalTime(), h24)
    val all = items.mapNotNull { i -> Rem.of(i)?.let { i to it } }.filter { !it.first.deleted }
    val open = all.filter { it.second.doneAt == 0L }.map { (i, r) ->
        val at = if (r.snoozed > 0) r.snoozed else Times.atMillis(r, zone)
        Row_(i, r, at, false, clock(at))
    }.sortedBy { it.at }
    val done = all.mapNotNull { (i, r) ->
        val t = maxOf(r.doneAt, r.lastDone)
        if (t == 0L) null else {
            val day = if (dayOf(t) == today) "" else dayName(dayOf(t), today) + ", "
            Row_(i, r, t, true, "Done, $day${clock(t)}")
        }
    }.sortedByDescending { it.at }
    fun dated(r: Row_, weekday: Boolean) = r.copy(
        label = (if (dayOf(r.at) == today.plusDays(1)) "Tomorrow" else dayOf(r.at).text(if (weekday) "EEE d" else "EEE d MMM")) + ", " + r.label,
    )
    val doneToday = done.filter { dayOf(it.at) == today }
    val dueToday = open.filter { dayOf(it.at) == today }
    val out = when (tab) {
        0 -> listOf(
            "Overdue" to open.filter { dayOf(it.at) < today }.map { it.copy(label = dayName(dayOf(it.at), today) + ", " + it.label) },
            "Today" to dueToday + doneToday,
        )
        1 -> {
            val later = open.filter { dayOf(it.at) > today }
            val week = today.plusDays(6)
            listOf("Today" to dueToday + doneToday, "This week" to later.filter { dayOf(it.at) <= week }.map { dated(it, true) }) +
                later.filter { dayOf(it.at) > week }
                    .groupBy { dayOf(it.at).text(if (dayOf(it.at).year == today.year) "MMMM" else "MMMM yyyy") }
                    .map { (m, rows) -> m to rows.map { dated(it, true) } }
        }
        2 -> listOf("" to open.filter { it.rem.repeat != null }.map {
            it.copy(label = repeatName(it.rem.repeat) + ", " + it.label)
        })
        else -> listOf("" to done)
    }
    return out.filter { it.second.isNotEmpty() }
}

@Composable
fun Tick(done: Boolean, size: Int = 26, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(Modifier.size(48.dp).clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        if (done) Box(Modifier.size(size.dp).background(p.ac, CircleShape), contentAlignment = Alignment.Center) {
            LineIcon("check", (size * .65f).dp, p.on, stroke = 3f)
        } else Box(Modifier.size(size.dp).border(1.8.dp, p.dim, CircleShape))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ReminderCard(row: Row_, tick: () -> Unit, open: () -> Unit, delete: () -> Unit) {
    val p = LocalPalette.current
    var drag by remember(row.item.id) { mutableFloatStateOf(0f) }
    Row(
        Modifier.padding(horizontal = 20.dp)
            .layout { m, c -> val x = m.measure(c); layout(x.width, x.height) { x.place(drag.roundToInt(), 0) } }
            .fillMaxWidth().heightIn(min = 70.dp).panel(p.pan, 22.dp)
            .pointerInput(row.item.id) {
                detectHorizontalDragGestures(
                    onDragEnd = { if (abs(drag) > 120.dp.toPx()) delete(); drag = 0f },
                    onDragCancel = { drag = 0f },
                ) { _, d -> drag += d }
            }
            .combinedClickable(onClick = open, onLongClick = delete)
            .padding(start = 6.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Tick(row.done, onClick = tick)
        Column(Modifier.weight(1f).padding(start = 4.dp, top = 10.dp, bottom = 10.dp)) {
            Text(row.item.title, style = face(Face.Strong, 17f, if (row.done) p.dim else p.tx), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(row.label, style = face(Face.Regular, 14.5f, p.dim))
        }
        if (row.rem.keeps) LineIcon("alarm-clock", 19.dp, p.cop)
        if (row.rem.repeat != null) LineIcon("repeat", 19.dp, p.cop, Modifier.padding(start = 8.dp))
    }
}

@Composable
fun Chip(text: String, on: Boolean, height: Int = 42, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(Modifier.height(height.dp).panel(if (on) p.ac else p.pan2, (height / 2).dp, onClick).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
        Text(text, style = face(Face.Strong, 15.5f, if (on) p.on else p.tx), maxLines = 1)
    }
}

private data class Undo(val text: String, val run: () -> Unit)

@Composable
fun RemindersScreen(state: UiState) {
    val p = LocalPalette.current
    val act = LocalActions.current
    var tab by remember { mutableIntStateOf(state.reminderTab) }
    var draft by remember { mutableStateOf(state.draft) }
    var undo by remember { mutableStateOf<Undo?>(null) }
    var text by remember { mutableStateOf("") }
    LaunchedEffect(state.draft) { state.draft?.let { draft = it; act.draftTaken() } }
    LaunchedEffect(undo) { if (undo != null) { delay(6000); undo = null } }
    fun add() {
        draft = Draft.from(text, state.now, state.h24)
        text = ""
    }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            ScreenTitle("Reminders")
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf("Today", "Coming", "Repeating", "Done").forEachIndexed { i, n -> Chip(n, tab == i, 38) { tab = i } }
            }
            val shown = sections(state.items, tab, state.now, state.h24)
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (shown.isEmpty()) item { Text("Nothing here.", Modifier.padding(24.dp), style = face(Face.Regular, 16f, p.dim)) }
                shown.forEach { (name, rows) ->
                    if (name.isNotEmpty()) item(key = "h$name") {
                        Text(name, Modifier.padding(start = 28.dp, top = 10.dp, bottom = 2.dp), style = face(Face.Strong, 15f, p.cop))
                    }
                    rows.forEach { row ->
                        item(key = "$name-${row.item.id}-${row.done}") {
                            ReminderCard(
                                row,
                                tick = {
                                    if (row.done) act.unfinish(row.item.id) else {
                                        act.finish(row.item.id)
                                        undo = Undo("Done") { act.unfinish(row.item.id) }
                                    }
                                },
                                open = { draft = Draft.of(row.item) },
                                delete = {
                                    act.delete(row.item.id)
                                    undo = Undo("Deleted") { act.restore(row.item) }
                                },
                            )
                        }
                    }
                }
            }
            undo?.let { u ->
                Row(
                    Modifier.padding(horizontal = 20.dp).fillMaxWidth().height(48.dp).panel(p.pan2, 24.dp).padding(start = 22.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(u.text, Modifier.weight(1f), style = face(Face.Regular, 16f, p.tx))
                    Text("Undo", Modifier.clickable { u.run(); undo = null }.padding(horizontal = 22.dp, vertical = 14.dp), style = face(Face.Strong, 15f, p.cop))
                }
            }
            BottomBar {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).panel(p.pan2, 28.dp).padding(start = 26.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f)) {
                        if (text.isEmpty()) Text("Remind me to…", style = face(Face.Regular, 17f, p.dim))
                        BasicTextField(
                            text, { text = it }, Modifier.fillMaxWidth(), textStyle = face(Face.Regular, 17f, p.tx),
                            cursorBrush = SolidColor(p.cop), singleLine = true,
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { add() }),
                        )
                    }
                    Box(Modifier.size(44.dp).clip(CircleShape).clickable { act.speak() }, contentAlignment = Alignment.Center) {
                        LineIcon("mic", 21.dp, p.tx, stroke = 2f)
                    }
                    Box(Modifier.padding(start = 8.dp).size(44.dp).clip(CircleShape).background(p.ac).clickable { add() }, contentAlignment = Alignment.Center) {
                        LineIcon("plus", 23.dp, p.on, stroke = 2.4f)
                    }
                }
            }
        }
        draft?.let { d -> ReminderSheet(state, d, onClose = { draft = null }) }
    }
}

/** A panel from the bottom over a dimmed page. */
@Composable
private fun Sheet(onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val p = LocalPalette.current
    androidx.activity.compose.BackHandler(enabled = LocalBack.current, onBack = onClose)
    CompositionLocalProvider(LocalPalette provides if (p.dark) p else p.copy(pan2 = p.bg)) {
    Box(Modifier.fillMaxSize().background(Color(0xA5000000)).pointerInput(Unit) { detectTapGestures { onClose() } }, contentAlignment = Alignment.BottomCenter) {
        Column(
            Modifier.statusBarsPadding().padding(top = 24.dp).widthIn(max = 560.dp).fillMaxWidth()
                .clip(androidx.compose.foundation.shape.RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)).background(p.pan)
                .pointerInput(Unit) { detectTapGestures { } }
                .navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(bottom = 20.dp),
        ) {
            Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 12.dp).size(40.dp, 4.dp).background(p.dim.copy(alpha = .47f), CircleShape))
            content()
        }
    }
}
}

@Composable
private fun Wide(text: String, main: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(modifier.height(56.dp).panel(if (main) p.ac else p.pan2, 28.dp, onClick), contentAlignment = Alignment.Center) {
        Text(text, style = face(Face.Strong, 17.5f, if (main) p.on else p.tx))
    }
}

@Composable
private fun SheetRow(icon: String, title: String, sub: String = "", onClick: () -> Unit, line: Boolean = true, end: @Composable () -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 60.dp).padding(start = 29.dp), verticalAlignment = Alignment.CenterVertically) {
        LineIcon(icon, 22.dp, p.cop)
        Column(Modifier.padding(start = 17.dp).weight(1f)) {
            Row(Modifier.padding(end = 24.dp).heightIn(min = 60.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                    Text(title, style = face(Face.Strong, 17f, p.tx))
                    if (sub.isNotEmpty()) Text(sub, style = face(Face.Regular, 14f, p.dim))
                }
                end()
            }
            if (line) Box(Modifier.padding(end = 24.dp).fillMaxWidth().height(1.dp).background(p.line))
        }
    }
}

@Composable
private fun Switch_(on: Boolean) {
    val p = LocalPalette.current
    Box(Modifier.size(50.dp, 30.dp).background(if (on) p.ac else p.line, CircleShape)) {
        Box(Modifier.padding(start = if (on) 24.dp else 4.dp, top = 4.dp).size(22.dp).background(if (on) p.on else p.dim, CircleShape))
    }
}

@Composable
fun ReminderSheet(state: UiState, start: Draft, onClose: () -> Unit, picking: Boolean = false) {
    val p = LocalPalette.current
    val act = LocalActions.current
    val zone = ZoneId.systemDefault()
    var d by remember(start) { mutableStateOf(start) }
    var pick by remember(start) { mutableStateOf(picking) }
    var repeating by remember(start) { mutableStateOf(false) }
    val duties = Duty.of(state.items)
    if (pick) {
        TimePick(state, d.at, onClose = { pick = false }) { d = d.copy(at = it, snoozed = 0); pick = false }
        return
    }
    fun setTime(at: Long) { d = d.copy(at = at, snoozed = 0) }
    Sheet(onClose) {
        BasicTextField(
            d.title, { d = d.copy(title = it) }, Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 28.dp),
            textStyle = face(Face.Title, 26f, p.tx), cursorBrush = SolidColor(p.ac),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            decorationBox = { inner -> Box { if (d.title.isEmpty()) Text("Remind me to…", style = face(Face.Title, 26f, p.dim)); inner() } },
        )
        if (d.heard.isNotEmpty()) FlowChips(Modifier.padding(start = 24.dp, end = 24.dp, top = 10.dp)) {
            d.heard.forEach {
                Box(Modifier.height(28.dp).border(1.dp, p.cop, CircleShape).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                    Text(it, style = face(Face.Medium, 13.5f, p.cop))
                }
            }
        }
        Text("When", Modifier.padding(start = 24.dp, top = 22.dp, bottom = 12.dp), style = face(Face.Strong, 15f, p.cop))
        val presets = Times.presets(state.now, duties, zone)
        FlowChips(Modifier.padding(start = 24.dp, end = 16.dp)) {
            presets.forEach { pre -> Chip(pre.label, d.at == pre.at) { setTime(pre.at) } }
            Chip("Pick…", presets.none { it.at == d.at }) { pick = true }
        }
        Spacer(Modifier.height(14.dp))
        val at = Times.local(d.at, zone)
        SheetRow("calendar", at.toLocalDate().text("EEE d MMMM") + ", " + Times.clock(at.toLocalTime(), state.h24), onClick = { pick = true }) {
            LineIcon("chevron-right", 20.dp, p.dim)
        }
        SheetRow("repeat", "Repeat", onClick = { repeating = !repeating }) {
            Text(repeatName(d.repeat), style = face(Face.Regular, 16f, p.dim), maxLines = 1)
            LineIcon("chevron-right", 20.dp, p.dim, Modifier.padding(start = 6.dp))
        }
        if (repeating) {
            val dom = at.dayOfMonth
            FlowChips(Modifier.padding(start = 24.dp, end = 16.dp, top = 8.dp, bottom = 8.dp)) {
                listOf(null, "day", "week", "month", "year").forEach { every ->
                    val r = every?.let { Repeat(it, dom = if (it == "month" || it == "year") dom else 0) }
                    Chip(repeatName(r), d.repeat?.every == every, 36) { d = d.copy(repeat = r); if (every != "week") repeating = false }
                }
            }
            if (d.repeat?.every == "week") FlowChips(Modifier.padding(start = 24.dp, end = 16.dp, bottom = 8.dp)) {
                weekdayNames.forEachIndexed { i, n ->
                    val days = d.repeat?.days.orEmpty()
                    Chip(n, i + 1 in days, 36) { d = d.copy(repeat = Repeat("week", if (i + 1 in days) days - (i + 1) else (days + (i + 1)).sorted())) }
                }
            }
        }
        SheetRow("alarm-clock", "Keep ringing", "Until I stop it", { d = d.copy(keeps = !d.keeps) }) { Switch_(d.keeps) }
        val due = if (d.snoozed > 0) d.snoozed else d.at
        val real = if (d.snoozed > 0) due else Times.waited(due, d.keeps, d.wait, duties, state.sleep, zone)
        val sub = if (real == due) "Waits until after, unless it’s urgent" else {
            val r = Times.local(real, zone)
            val day = if (r.toLocalDate() == at.toLocalDate()) "" else r.toLocalDate().text(" 'on' EEE d MMM")
            "Will ring at ${Times.clock(r.toLocalTime(), state.h24)}$day"
        }
        SheetRow("pill", "This is for my pills", "Done fills today's ticks", { d = d.copy(pills = !d.pills) }) { Switch_(d.pills) }
        SheetRow("moon", "Let me fly and sleep", sub, { d = d.copy(wait = !d.wait) }, line = false) { Switch_(d.wait && !d.keeps) }
        Wide("Save", true, Modifier.padding(start = 20.dp, end = 20.dp, top = 28.dp).fillMaxWidth()) {
            if (d.title.isNotBlank()) {
                // A repeat picked on a day it doesn't fall on starts at its first day that does.
                var rem = d.rem(zone)
                // A new date moves the day of the month with it.
                rem.repeat?.takeIf { (it.every == "month" || it.every == "year") && d.at != start.at }
                    ?.let { rem = rem.copy(repeat = it.copy(dom = at.dayOfMonth)) }
                val days = rem.repeat?.days.orEmpty()
                if (days.isNotEmpty() && at.dayOfWeek.value !in days) rem = rem.copy(at = Times.next(rem, rem.at, zone))
                act.saveReminder(d.id, d.title.trim(), rem)
                if (d.dropId.isNotEmpty()) act.delete(d.dropId)
                onClose()
            }
        }
    }
}

/** Chips that wrap to the next line. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlowChips(modifier: Modifier, content: @Composable () -> Unit) {
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

/** Three lines of a wheel: drag, or tap the one above or below. */
@Composable
private fun Wheel(shown: (Int) -> String, step: (Int) -> Unit, modifier: Modifier, type: (() -> Unit)? = null) {
    val p = LocalPalette.current
    val move by rememberUpdatedState(step)
    Column(
        modifier.pointerInput(Unit) {
            var sum = 0f
            detectVerticalDragGestures(onDragStart = { sum = 0f }) { _, dy ->
                sum += dy
                val n = (sum / 36.dp.toPx()).toInt()
                if (n != 0) { move(-n); sum -= n * 36.dp.toPx() }
            }
        },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        listOf(-1, 0, 1).forEach { off ->
            Box(Modifier.fillMaxWidth().height(52.dp).clickable { if (off != 0) move(off) else type?.invoke() }, contentAlignment = Alignment.Center) {
                Text(shown(off), style = face(Face.Title, if (off == 0) 30f else 22f, if (off == 0) p.tx else p.dim))
            }
        }
    }
}

@Composable
fun TimeWheel(time: LocalTime, h24: Boolean, set: (LocalTime) -> Unit) {
    val p = LocalPalette.current
    var typing by remember { mutableStateOf(false) }
    val now by rememberUpdatedState(time)
    fun hourText(t: LocalTime) = if (h24) "%02d".format(t.hour) else ((t.hour + 11) % 12 + 1).toString()
    // From an odd minute, the first step lands on the five.
    fun minutes(t: LocalTime, n: Int): LocalTime {
        val down = t.minute / 5 * 5
        val base = if (n < 0 && t.minute % 5 != 0) down + 5 else down
        return t.withMinute(if (n == 0) t.minute else Math.floorMod(base + n * 5, 60))
    }
    Box(Modifier.padding(horizontal = 20.dp).fillMaxWidth().height(156.dp)) {
        Box(Modifier.align(Alignment.Center).fillMaxWidth().height(52.dp).background(p.pan2, androidx.compose.foundation.shape.RoundedCornerShape(18.dp)))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            Wheel({ hourText(now.plusHours(it.toLong())) }, { set(now.plusHours(it.toLong())) }, Modifier.width(80.dp)) { typing = true }
            Text(":", Modifier.align(Alignment.CenterVertically), style = face(Face.Title, 28f, p.tx))
            Wheel({ "%02d".format(minutes(now, it).minute) }, { set(minutes(now, it)) }, Modifier.width(80.dp)) { typing = true }
            if (!h24) Wheel(
                { off -> val pm = now.hour >= 12; if (off == 0) (if (pm) "PM" else "AM") else if (off < 0 && pm) "AM" else if (off > 0 && !pm) "PM" else "" },
                { n -> if ((n > 0) == (now.hour < 12)) set(now.plusHours(12)) }, Modifier.width(80.dp),
            )
        }
    }
    if (typing) {
        var typed by remember { mutableStateOf("") }
        val apply = {
            val digits = typed.filter { it.isDigit() }
            val h = if (digits.length > 2) digits.dropLast(2).toInt() else digits.toIntOrNull()
            val m = if (digits.length > 2) digits.takeLast(2).toInt() else 0
            if (h != null && m < 60) {
                if (h24 && h < 24) set(LocalTime.of(h, m))
                if (!h24 && h in 1..12) set(LocalTime.of(h % 12 + if (now.hour >= 12) 12 else 0, m))
            }
            typing = false
        }
        Dialog({ typing = false }) {
            Column(Modifier.background(p.pan, androidx.compose.foundation.shape.RoundedCornerShape(24.dp)).padding(24.dp)) {
                Text("Type the time, like 1137", style = face(Face.Regular, 14f, p.dim))
                BasicTextField(
                    typed, { typed = it.take(5) }, Modifier.padding(vertical = 16.dp), textStyle = face(Face.Title, 34f, p.tx),
                    cursorBrush = SolidColor(p.ac), singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { apply() }),
                )
                Wide("Set", true, Modifier.fillMaxWidth()) { apply() }
            }
        }
    }
}

@Composable
fun TimePick(state: UiState, start: Long, onClose: () -> Unit, set: (Long) -> Unit) {
    val p = LocalPalette.current
    val zone = ZoneId.systemDefault()
    var date by remember { mutableStateOf(Times.local(start, zone).toLocalDate()) }
    var time by remember { mutableStateOf(Times.local(start, zone).toLocalTime()) }
    var month by remember { mutableStateOf(YearMonth.from(date)) }
    val dots = remember(state.items) { Times.dutyDays(Duty.of(state.items), zone) }
    Sheet(onClose) {
        Row(Modifier.padding(start = 24.dp, end = 8.dp, top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(month.atDay(1).text("MMMM yyyy"), Modifier.weight(1f), style = face(Face.Title, 24f, p.tx))
            listOf("chevron-left" to -1L, "chevron-right" to 1L).forEach { (icon, n) ->
                Box(Modifier.size(44.dp).clip(CircleShape).clickable { month = month.plusMonths(n) }, contentAlignment = Alignment.Center) {
                    LineIcon(icon, 24.dp, if (n < 0) p.dim else p.tx)
                }
            }
        }
        Column(Modifier.padding(horizontal = 20.dp)) {
            Row { "MTWTFSS".forEach { Text(it.toString(), Modifier.weight(1f).padding(vertical = 6.dp), style = face(Face.Medium, 13.5f, p.dim), textAlign = TextAlign.Center) } }
            val lead = month.atDay(1).dayOfWeek.value - 1
            (0 until (lead + month.lengthOfMonth() + 6) / 7).forEach { week ->
                Row {
                    (0..6).forEach { wd ->
                        val n = week * 7 + wd - lead + 1
                        Box(Modifier.weight(1f).height(47.dp), contentAlignment = Alignment.Center) {
                            if (n in 1..month.lengthOfMonth()) {
                                val day = month.atDay(n)
                                val on = day == date
                                Box(
                                    Modifier.size(40.dp).clip(CircleShape).background(if (on) p.ac else Color.Transparent).clickable { date = day },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text("$n", style = face(if (on) Face.Strong else Face.Medium, 16.5f, if (on) p.on else p.tx))
                                    if (day in dots) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 3.dp).size(4.5.dp).background(if (on) p.on else p.cop, CircleShape))
                                }
                            }
                        }
                    }
                }
            }
        }
        Row(Modifier.padding(start = 28.dp, top = 8.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(6.dp).background(p.cop, CircleShape))
            Text("A dot is a duty day", Modifier.padding(start = 9.dp), style = face(Face.Regular, 14f, p.dim))
        }
        TimeWheel(time, state.h24) { time = it }
        Text("Tap the time to type it", Modifier.align(Alignment.CenterHorizontally).padding(vertical = 10.dp), style = face(Face.Regular, 14f, p.dim))
        Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Wide("Cancel", false, Modifier.weight(1f), onClose)
            Wide("Set", true, Modifier.weight(1f)) { set(Times.millis(date.atTime(time), zone)) }
        }
    }
}

/** Full screen for "Keep ringing". [done] gets 0 for Done, or the time to ring again. */
@Composable
fun RingScreen(title: String, note: String, now: Long = System.currentTimeMillis(), h24: Boolean? = null, pills: Boolean = false, done: (Long) -> Unit) {
    val p = LocalPalette.current
    val zone = ZoneId.systemDefault()
    val twentyFour = h24 ?: android.text.format.DateFormat.is24HourFormat(androidx.compose.ui.platform.LocalContext.current)
    val at = Times.local(now, zone)
    Box(Modifier.fillMaxSize().background(p.bg), contentAlignment = Alignment.TopCenter) {
        // Centre at (206, 330) on the drawing; the disc sits 45.1% down the picture.
        Box(Modifier.fillMaxWidth().offset(y = 330.dp - 720.dp * (910f / 1240f) * 0.451f), contentAlignment = Alignment.TopCenter) { Hole(720.dp, false) }
        Column(Modifier.fillMaxSize()) {
            Spacer(Modifier.height(430.dp))
            Box(Modifier.fillMaxWidth().height(170.dp).background(Brush.verticalGradient(listOf(Color.Transparent, p.bg))))
            Box(Modifier.fillMaxWidth().weight(1f).background(p.bg))
        }
        Column(Modifier.widthIn(max = 460.dp).fillMaxSize().systemBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(Times.clock(at.toLocalTime(), twentyFour), Modifier.padding(top = 30.dp), style = face(Face.Title, 46f, p.tx))
            Text(at.toLocalDate().text("EEEE, d MMMM"), style = face(Face.Medium, 16f, p.dim))
            Spacer(Modifier.weight(1f))
            Text(title, Modifier.padding(horizontal = 24.dp), style = face(Face.Title, 32f, p.tx), textAlign = TextAlign.Center, maxLines = 3)
            if (note.isNotEmpty()) Text(note, Modifier.padding(horizontal = 24.dp, vertical = 4.dp), style = face(Face.Regular, 16f, p.dim), textAlign = TextAlign.Center, maxLines = 2)
            val today = at.toLocalDate()
            val tonight = Times.millis(today.atTime(20, 0), zone)
            val later = listOfNotNull(
                if (pills) "After I eat" to now + 45 * MINUTE else "10 min" to now + 10 * MINUTE, ("1 hour" to now + 60 * MINUTE).takeIf { !pills }, ("Tonight" to tonight).takeIf { tonight > now },
                "Tomorrow" to Times.millis(today.plusDays(1).atTime(11, 0), zone),
            )
            Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 30.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                later.forEach { (label, until) ->
                    Box(Modifier.weight(1f).height(52.dp).panel(p.pan2, 20.dp) { done(until) }, contentAlignment = Alignment.Center) {
                        Text(label, style = face(Face.Strong, 14.5f, p.tx), maxLines = 1)
                    }
                }
            }
            Row(
                Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp).fillMaxWidth().height(84.dp).panel(p.ac, 42.dp) { done(0) },
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon("check", 26.dp, p.on, stroke = 2.6f)
                Text(if (pills) "Took all" else "Done", Modifier.padding(start = 12.dp), style = face(Face.Title, 24f, p.on))
            }
            Text("Rings until you tap Done or a snooze", Modifier.padding(top = 26.dp, bottom = 24.dp), style = face(Face.Regular, 14f, p.dim))
        }
    }
}
