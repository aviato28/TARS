package com.vesper28.gargantua.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vesper28.gargantua.data.*

import kotlinx.coroutines.delay
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

/** A panel from the bottom over a dimmed page. */
@Composable
fun BottomSheet(onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val p = LocalPalette.current
    androidx.activity.compose.BackHandler(enabled = LocalBack.current, onBack = onClose)
    Box(Modifier.fillMaxSize().background(Color(0xA5000000)).pointerInput(Unit) { detectTapGestures { onClose() } }, contentAlignment = Alignment.BottomCenter) {
        Column(
            Modifier.statusBarsPadding().padding(top = 24.dp).widthIn(max = 560.dp).fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)).background(p.pan).pointerInput(Unit) { detectTapGestures { } }
                .navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 20.dp),
        ) {
            Box(Modifier.align(Alignment.CenterHorizontally).padding(vertical = 12.dp).size(40.dp, 4.dp).background(p.dim.copy(alpha = .47f), CircleShape))
            content()
        }
    }
}

@Composable
fun BigButton(text: String, main: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(modifier.padding(top = 12.dp).fillMaxWidth().height(56.dp).panel(if (main) p.ac else p.pan2, 28.dp, onClick), contentAlignment = Alignment.Center) {
        Text(text, style = face(Face.Strong, 17f, if (main) p.on else p.tx))
    }
}

/** A sheet of words to fill in. [fields] are (label, starting value). */
@Composable
fun Prompt(title: String, fields: List<Pair<String, String>>, onClose: () -> Unit, onDelete: (() -> Unit)? = null, save: (List<String>) -> Unit) {
    val p = LocalPalette.current
    val values = remember(title) { mutableStateListOf(*fields.map { it.second }.toTypedArray()) }
    val done = { if (values.firstOrNull()?.isNotBlank() == true) { save(values.map { it.trim() }); onClose() } }
    BottomSheet(onClose) {
        Text(title, style = face(Face.Title, 24f, p.tx))
        fields.forEachIndexed { i, (label, _) ->
            Box(Modifier.padding(top = 12.dp).fillMaxWidth().panel(p.bg, 18.dp).padding(16.dp)) {
                if (values[i].isEmpty()) Text(label, style = face(Face.Regular, 17f, p.dim))
                BasicTextField(
                    values[i], { values[i] = it }, Modifier.fillMaxWidth(), textStyle = face(Face.Regular, 17f, p.tx), cursorBrush = SolidColor(p.cop), maxLines = 8,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                )
            }
        }
        BigButton("Save", true) { done() }
        if (onDelete != null) BigButton("Delete") { onDelete(); onClose() }
    }
}

@Composable
fun Menu(title: String, options: List<Pair<String, () -> Unit>>, onClose: () -> Unit) {
    val p = LocalPalette.current
    BottomSheet(onClose) {
        Text(title, style = face(Face.Title, 24f, p.tx), maxLines = 2)
        options.forEach { (name, run) -> BigButton(name) { onClose(); run() } }
    }
}

/** A one-line box with a plus, at the foot of a list. */
@Composable
fun AddBar(hint: String, mic: (() -> Unit)? = null, add: (String) -> Unit) {
    val p = LocalPalette.current
    var text by remember { mutableStateOf("") }
    val send = { if (text.isNotBlank()) { add(text.trim()); text = "" } }
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).panel(p.pan2, 28.dp).padding(start = 26.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            if (text.isEmpty()) Text(hint, style = face(Face.Regular, 17f, p.dim))
            BasicTextField(
                text, { text = it }, Modifier.fillMaxWidth(), textStyle = face(Face.Regular, 17f, p.tx), cursorBrush = SolidColor(p.cop), singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { send() }),
            )
        }
        if (mic != null) Box(Modifier.size(44.dp).clip(CircleShape).clickable(onClick = mic), contentAlignment = Alignment.Center) { LineIcon("mic", 21.dp, p.tx, stroke = 2f) }
        Box(Modifier.padding(start = 8.dp).size(44.dp).clip(CircleShape).background(p.ac).clickable { send() }, contentAlignment = Alignment.Center) {
            LineIcon("plus", 23.dp, p.on, stroke = 2.4f)
        }
    }
}

@Composable
fun UndoBar(text: String, undo: () -> Unit, change: (() -> Unit)? = null) {
    val p = LocalPalette.current
    Row(Modifier.padding(horizontal = 20.dp).fillMaxWidth().heightIn(min = 48.dp).panel(p.pan2, 24.dp).padding(start = 22.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), style = face(Face.Regular, 16f, p.tx), maxLines = 2)
        Text("Undo", Modifier.clickable(onClick = undo).padding(14.dp), style = face(Face.Strong, 15f, p.cop))
        if (change != null) Text("Change", Modifier.clickable(onClick = change).padding(14.dp), style = face(Face.Strong, 15f, p.cop))
    }
}

// Watchlist and Reading

private fun tint(title: String): List<Color> = listOf(
    Color(38, 70, 82) to Color(16, 24, 34), Color(128, 58, 40) to Color(40, 18, 22), Color(92, 30, 40) to Color(24, 14, 20),
    Color(52, 78, 60) to Color(18, 28, 26), Color(118, 88, 48) to Color(38, 28, 22), Color(60, 58, 104) to Color(22, 20, 40),
)[Math.floorMod(title.hashCode(), 6)].toList()

private fun kindName(i: Item) = when (i.json().str("type")) { "show" -> "Show"; "movie" -> "Film"; else -> i.json().str("by") }

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Poster(item: Item, modifier: Modifier, hold: () -> Unit, open: () -> Unit) {
    val p = LocalPalette.current
    val file = item.json().str("poster")
    val image = if (file.isEmpty()) null else rememberPicture(file, 500)
    Box(modifier.aspectRatio(118f / 176f).clip(RoundedCornerShape(16.dp)).background(p.pan).combinedClickable(onClick = open, onLongClick = hold)) {
        if (image != null) {
            Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(.45f to Color.Transparent, 1f to Color(0xE6000000))))
        } else if (item.json().optInt("found") == 1) Box(Modifier.fillMaxSize().background(Brush.linearGradient(tint(item.title))))
        else LineIcon("image", 28.dp, p.dim, Modifier.align(Alignment.TopCenter).padding(top = 50.dp), stroke = 1.6f)
        val art = image != null || item.json().optInt("found") == 1
        Column(Modifier.align(Alignment.BottomStart).padding(start = 12.dp, end = 10.dp, bottom = 10.dp)) {
            Text(item.title, style = face(Face.Strong, 17f, if (art) Color(0xFFF5F0E8) else p.tx, 21f), maxLines = 3, overflow = TextOverflow.Ellipsis)
            Text(if (art) kindName(item) else "No artwork yet", style = face(Face.Regular, 12.5f, if (art) Color(0xFFCFC7C0) else p.dim), maxLines = 1)
        }
    }
}

@Composable
fun WallScreen(state: UiState, wall: Wall, pageId: String) {
    val p = LocalPalette.current
    val act = LocalActions.current
    var tab by remember { mutableIntStateOf(0) }
    var held by remember { mutableStateOf<Item?>(null) }
    var moving by remember { mutableStateOf<Item?>(null) }
    var editing by remember { mutableStateOf<Item?>(null) }
    var removed by remember { mutableStateOf<Item?>(null) }
    var later by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(removed) { if (removed != null) { delay(6000); removed = null } }
    val all = state.kind(wall.kind).sortedByDescending { it.updatedAt }
    val shown = all.filter { it.json().str("state").ifEmpty { "todo" } == States[tab] }
    fun remove(i: Item) { act.edit { it.remove(i.id) }; removed = i }
    fun add(title: String) = act.edit { it.addTitle(wall.kind, title, States[tab]) }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            ScreenTitle(wall.title)
            // Only once the other side has actually written here.
            if (wall.kind == "watch" && all.any { it.json().str("ask").isNotEmpty() || it.json().optBoolean("keep") }) {
                Row(Modifier.padding(start = 24.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    LineIcon("moon", 16.dp, p.tx)
                    Text("In step with Penumbra Plus", Modifier.padding(start = 9.dp), style = face(Face.Regular, 14.5f, p.dim))
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                wall.tabs.forEachIndexed { i, n -> Chip(n, tab == i, 38) { tab = i } }
            }
            BoxWithConstraints(Modifier.weight(1f)) {
                val columns = (maxWidth / 130.dp).toInt().coerceIn(3, 6)
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    (shown + null).chunked(columns).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            row.forEach { item ->
                                if (item != null) Poster(item, Modifier.weight(1f), { held = item }) { act.open("title:${item.id}") }
                                else Box(
                                    Modifier.weight(1f).aspectRatio(118f / 176f).border(1.6.dp, p.line, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp))
                                        .clickable { editing = Item("", wall.kind) },
                                    contentAlignment = Alignment.Center,
                                ) { LineIcon("plus", 28.dp, p.dim) }
                            }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                    PageBlocks(state, pageId)
                    Text("Hold a poster to edit or remove it", Modifier.fillMaxWidth().padding(14.dp), style = face(Face.Regular, 14f, p.dim), textAlign = TextAlign.Center)
                }
            }
            removed?.let { r -> UndoBar("Removed", { act.restore(r); removed = null }) }
            BottomBar { AddBar("Add a title…", { act.hear { add(it) } }) { add(it) } }
        }
        held?.let { i ->
            Menu(i.title, listOf("Edit" to { editing = i }, "Move to" to { moving = i }, "Remove" to { remove(i) })) { held = null }
        }
        moving?.let { i ->
            val other = Walls.first { it != wall }
            val here = wall.tabs.mapIndexed { n, name -> name to { act.edit { s -> s.update(i.id) { it.put("state", States[n]) } } } }
            Menu("Move to", here + (other.title to { act.edit { s -> s.addTitle(other.kind, i.title); s.remove(i.id); Unit } })) { moving = null }
        }
        editing?.let { i ->
            Prompt(if (i.id.isEmpty()) "Add a title" else "Edit", listOf("Title" to i.title) + if (i.id.isEmpty()) emptyList() else listOf("Note" to i.json().str("note")), { editing = null }) { v ->
                if (i.id.isEmpty()) add(v[0]) else act.edit { s ->
                    s.update(i.id) { o -> o.put("note", v[1]); if (v[0] != i.title) o.put("found", 0).put("poster", "") }
                    s.rename(i.id, v[0])
                }
            }
        }
        // Taken off the list on the other side: ask before it goes here.
        all.firstOrNull { it.json().str("ask") == "removed" && it.id !in later }?.let { i ->
            val keep = { act.edit { s -> s.update(i.id) { it.put("ask", "").put("keep", true) } } }
            BottomSheet({ later = later + i.id }) {
                Text("${i.title} is off your list", style = face(Face.Title, 26f, p.tx))
                Text("You removed it in Penumbra Plus, " + SimpleDateFormat("d MMM 'at' h:mm a", Locale.ENGLISH).format(Date(i.updatedAt)) + ".", Modifier.padding(top = 8.dp, bottom = 16.dp), style = face(Face.Regular, 16f, p.dim))
                BigButton("Remove it here too", true) { remove(i) }
                BigButton("Keep it here") { keep() }
                Text("New titles come across without asking", Modifier.fillMaxWidth().padding(top = 20.dp), style = face(Face.Regular, 14f, p.dim), textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
fun TitleScreen(state: UiState, id: String) {
    val p = LocalPalette.current
    val act = LocalActions.current
    val item = state.item(id)
    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 24.dp).padding(bottom = 24.dp)) {
        Box(Modifier.padding(top = 16.dp).size(44.dp).clip(CircleShape).clickable { act.back() }, contentAlignment = Alignment.Center) { LineIcon("chevron-left", 26.dp, p.tx) }
        if (item == null) return@Column
        val body = item.json()
        Poster(item, Modifier.padding(top = 10.dp).width(200.dp).align(Alignment.CenterHorizontally), {}) {}
        Text(item.title, Modifier.padding(top = 18.dp), style = face(Face.Title, 30f, p.tx))
        val line = listOf(kindName(item), body.str("year")).filter { it.isNotEmpty() }.joinToString(" · ")
        if (line.isNotEmpty()) Text(line, style = face(Face.Regular, 15f, p.dim))
        if (body.str("note").isNotEmpty()) Text(body.str("note"), Modifier.padding(top = 12.dp), style = face(Face.Regular, 17f, p.tx, 26f))
        val matches = body.optJSONArray("matches").objects()
        if (matches.size > 1) {
            BigButton("Not this one") { act.choose(id, matches.drop(1)) }
            matches.drop(1).forEachIndexed { i, m ->
                BigButton(listOf(m.str("title"), m.str("year")).filter { it.isNotEmpty() }.joinToString(", ")) { act.choose(id, listOf(m) + matches.filterIndexed { n, _ -> n != i + 1 }) }
            }
        } else if (body.optInt("found") == 1) BigButton("Not this one") { act.choose(id, emptyList()) }
    }
}

// Pills

@Composable
fun PillsScreen(state: UiState) {
    val p = LocalPalette.current
    val act = LocalActions.current
    val today = state.today
    val pills = Pills.pills(state.items)
    val taken = Pills.taken(state.items, today)
    var month by remember { mutableStateOf(YearMonth.from(today)) }
    var editing by remember { mutableStateOf<Item?>(null) }
    var list by remember { mutableStateOf(false) }
    val note = state.kind("reminder").mapNotNull { Rem.of(it) }.firstOrNull { it.pills && it.note.isNotEmpty() }?.note.orEmpty()
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 24.dp)) {
            ScreenTitle("Pills", note)
            Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (pills.isNotEmpty()) {
                    Row(
                        Modifier.padding(top = 4.dp).fillMaxWidth().height(64.dp).panel(p.ac, 32.dp) { act.edit { it.take("") } },
                        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LineIcon("check", 24.dp, p.on, stroke = 2.6f)
                        Text(if (taken.containsAll(pills.map { it.id })) "All taken" else "Took them all", Modifier.padding(start = 12.dp), style = face(Face.Strong, 18.5f, p.on))
                    }
                    Text("Or one at a time", Modifier.padding(start = 8.dp, top = 12.dp), style = face(Face.Strong, 15f, p.cop))
                    pills.forEach { pill -> TickRow(pill.title, pill.id in taken) { act.edit { it.take(pill.id) } } }
                }
                Text(
                    if (list) "Done" else if (pills.isEmpty()) "Add your pills" else "Edit the list",
                    Modifier.clickable { list = !list }.padding(8.dp), style = face(Face.Strong, 15f, p.cop),
                )
                if (list || pills.isEmpty()) {
                    if (list) pills.forEach { pill ->
                        Box(Modifier.fillMaxWidth().height(52.dp).panel(p.pan, 20.dp) { editing = pill }.padding(start = 18.dp), contentAlignment = Alignment.CenterStart) {
                            Text(pill.title, style = face(Face.Strong, 16f, p.tx))
                        }
                    }
                    AddBar("Add a pill…") { name -> act.edit { s -> s.save(Item(s.newId("pill"), "pill", ord = (pills.maxOfOrNull { it.ord } ?: 0) + 1, title = name)) } }
                }
                val first = Pills.first(state.items)
                Column(Modifier.padding(top = 12.dp).fillMaxWidth().panel(p.pan, 26.dp).padding(18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.clickable { month = month.minusMonths(1) }.padding(4.dp)) { LineIcon("chevron-left", 22.dp, p.dim) }
                        Text(month.atDay(1).format(DateTimeFormatter.ofPattern(if (month.year == today.year) "MMMM" else "MMMM yyyy", Locale.ENGLISH)), style = face(Face.Strong, 21f, p.tx))
                        if (month < YearMonth.from(today)) Box(Modifier.clickable { month = month.plusMonths(1) }.padding(4.dp)) { LineIcon("chevron-right", 22.dp, p.dim) }
                        Spacer(Modifier.weight(1f))
                        val n = Pills.missed(state.items, month, today)
                        if (n > 0) Text("Missed $n ${if (n == 1) "day" else "days"}", style = face(Face.Medium, 15f, p.cop))
                    }
                    Row(Modifier.padding(top = 10.dp)) {
                        "MTWTFSS".forEach { Text(it.toString(), Modifier.weight(1f), style = face(Face.Medium, 13f, p.dim), textAlign = TextAlign.Center) }
                    }
                    val lead = month.atDay(1).dayOfWeek.value - 1
                    (0 until (lead + month.lengthOfMonth() + 6) / 7).forEach { week ->
                        Row {
                            (0..6).forEach { wd ->
                                val n = week * 7 + wd - lead + 1
                                Box(Modifier.weight(1f).height(37.dp), contentAlignment = Alignment.Center) {
                                    if (n in 1..month.lengthOfMonth()) {
                                        val s = Pills.state(state.items, month.atDay(n), today, first)
                                        val (mod, color) = when (s) {
                                            Pills.Day.Full -> Modifier.background(p.ac, CircleShape) to p.on
                                            Pills.Day.Some -> Modifier.background(p.ac.copy(alpha = .31f), CircleShape) to p.tx
                                            Pills.Day.Missed -> Modifier.border(1.6.dp, p.cop, CircleShape) to p.cop
                                            Pills.Day.Open -> Modifier to p.dim
                                        }
                                        Box(Modifier.size(29.dp).then(mod), contentAlignment = Alignment.Center) { Text("$n", style = face(Face.Strong, 14f, color)) }
                                    }
                                }
                            }
                        }
                    }
                    Text("Full: all.  Faint: some.  Ring: missed.", Modifier.fillMaxWidth().padding(top = 10.dp), style = face(Face.Regular, 13.5f, p.dim), textAlign = TextAlign.Center)
                }
            }
        }
        editing?.let { pill ->
            Prompt("Pill", listOf("Name" to pill.title), { editing = null }, onDelete = { act.edit { it.remove(pill.id) } }) { v -> act.edit { it.rename(pill.id, v[0]) } }
        }
    }
}

// Lists by name: Layovers and Gift ideas

@Composable
fun NamesScreen(state: UiState, page: String) {
    val p = LocalPalette.current
    val act = LocalActions.current
    val gifts = page == "gifts"
    val block = "$page-list"
    val groups = Edits.list(state.item(block)?.json() ?: JSONObject(), "groups")
    var chosen by remember { mutableStateOf("") }
    val group = groups.firstOrNull { it.str("id") == chosen } ?: groups.firstOrNull()
    var naming by remember { mutableStateOf<JSONObject?>(null) }
    var line by remember { mutableStateOf<JSONObject?>(null) }
    fun change(f: (JSONObject) -> Unit) = act.edit { it.update(block) { o -> f(o) } }
    fun inGroup(f: (JSONObject) -> Unit) = change { o -> Edits.list(o, "groups").firstOrNull { it.str("id") == group?.str("id") }?.let(f) }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            ScreenTitle(if (gifts) "Gift ideas" else "Layovers", if (gifts) "Tick means bought" else "What's worth eating or doing")
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                groups.forEach { g -> Chip(g.str("name"), g === group, 38) { if (g === group) naming = g else chosen = g.str("id") } }
                Chip("+ Name", false, 38) { naming = JSONObject() }
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (group == null) Text(if (gifts) "Add a person to start." else "Add a city to start.", Modifier.padding(4.dp), style = face(Face.Regular, 16f, p.dim))
                else {
                    Edits.list(group, "lines").forEach { l ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(1f)) {
                                TickRow(l.str("text"), l.optBoolean("done")) {
                                    inGroup { g -> Edits.list(g, "lines").firstOrNull { it.str("id") == l.str("id") }?.let { it.put("done", !it.optBoolean("done")).put("at", System.currentTimeMillis()) } }
                                }
                            }
                            Box(Modifier.clip(CircleShape).clickable { line = l }.padding(12.dp)) { LineIcon("pencil", 18.dp, p.dim) }
                        }
                    }
                }
            }
            if (group != null) BottomBar { AddBar("Add a line…") { text -> act.edit { it.addUnder(page, group.str("id"), text) } } }
        }
        naming?.let { g ->
            val isNew = g.str("id").isEmpty()
            Prompt(
                if (gifts) "Person" else "City", listOf("Name" to g.str("name")), { naming = null },
                onDelete = if (isNew) null else ({ change { o -> Edits.put(o, "groups", Edits.list(o, "groups").filter { it.str("id") != g.str("id") }) } }),
            ) { v ->
                if (isNew) act.edit { s -> s.page(page, if (gifts) "Gift ideas" else "Layovers", if (gifts) "gift" else "map-pin"); s.addName(page, v[0]); Unit }
                else inGroup { it.put("name", v[0]) }
            }
        }
        line?.let { l ->
            fun rows(f: (List<JSONObject>) -> List<JSONObject>) = inGroup { Edits.put(it, "lines", f(Edits.list(it, "lines"))) }
            Prompt("Line", listOf("Text" to l.str("text")), { line = null }, onDelete = { rows { r -> r.filter { it.str("id") != l.str("id") } } }) { v ->
                rows { r -> r.onEach { if (it.str("id") == l.str("id")) it.put("text", v[0]) } }
            }
        }
    }
}

// Journal mood

@Composable
fun MoodRow(state: UiState) {
    val p = LocalPalette.current
    val act = LocalActions.current
    fun of(day: LocalDate) = state.item("mood-$day")?.json()?.optInt("n") ?: 0
    Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp).fillMaxWidth().panel(p.pan, 24.dp).padding(horizontal = 20.dp, vertical = 14.dp)) {
        Text("How was today?", style = face(Face.Strong, 16f, p.tx))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            (1..5).forEach { n ->
                val on = n <= of(state.today)
                Box(
                    Modifier.size(48.dp).clip(CircleShape).clickable {
                        act.edit { s -> s.update("mood-${state.today}", Item("mood-${state.today}", "mood")) { it.put("date", state.today.toString()).put("n", n) } }
                    },
                    contentAlignment = Alignment.Center,
                ) { Box(Modifier.size(24.dp).then(if (on) Modifier.background(p.ac, CircleShape) else Modifier.border(1.8.dp, p.dim, CircleShape))) }
            }
        }
        Row(Modifier.padding(top = 6.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            (13 downTo 0).forEach { back ->
                val n = of(state.today.minusDays(back.toLong()))
                Box(Modifier.size(10.dp).background(if (n == 0) p.off else p.ac.copy(alpha = .2f + n * .16f), CircleShape))
            }
        }
    }
}

// Move a dropped item

@Composable
fun MoveSheet(state: UiState, drop: Item, onClose: () -> Unit) {
    val act = LocalActions.current
    var gift by remember { mutableStateOf(false) }
    val words = drop.json().str("text").ifEmpty { drop.title }
    val isText = drop.json().optJSONArray("files").objects().isEmpty()
    fun go(f: suspend (Store) -> Unit) = act.edit(f)
    fun filed(f: Filed) = go { s -> if (s.file(f) != null) s.remove(drop.id) }
    val options = buildList<Pair<String, () -> Unit>> {
        if (isText) {
            add("Watchlist" to { filed(Filed.Watch(words)) })
            add("Reading" to { filed(Filed.Read(words)) })
            add("Shopping" to { filed(Filed.Buy(words)) })
        }
        state.pages.filter { wallOf(it.id) == null && it.id != "gifts" && it.id != "layovers" }.forEach { page ->
            val tabs = page.json().optJSONArray("tabs")
            val names = (0 until (tabs?.length() ?: 0)).map { tabs!!.optString(it) }
            if (names.isEmpty()) add(page.title to { go { it.moveDrop(drop, page.id, "") } })
            else names.forEach { tab -> add("${page.title}, $tab" to { go { it.moveDrop(drop, page.id, tab) } }) }
        }
    }
    if (gift) Prompt("Gift for", listOf("Name" to ""), onClose) { v -> filed(Filed.Gift(words, v[0])) }
    else BottomSheet(onClose) {
        Text("Move to", style = face(Face.Title, 24f, LocalPalette.current.tx))
        if (isText) BigButton("Gift ideas") { gift = true }
        options.forEach { (name, run) -> BigButton(name) { run(); onClose() } }
    }
}
