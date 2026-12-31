package com.vesper28.gargantua.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import com.vesper28.gargantua.data.Walls
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import com.vesper28.gargantua.data.Edits
import com.vesper28.gargantua.data.wallOf
import kotlinx.coroutines.delay
import androidx.compose.foundation.border
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vesper28.gargantua.data.Item
import com.vesper28.gargantua.data.Logic
import com.vesper28.gargantua.data.objects
import com.vesper28.gargantua.data.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun ScreenTitle(title: String, note: String = "") {
    val p = LocalPalette.current
    // Title baseline at drawn y 96.
    Box(Modifier.fillMaxWidth().height(if (note.isEmpty()) 72.dp else 98.dp)) {
        Text(title, Modifier.padding(horizontal = 24.dp).baseline(56.dp), style = face(Face.Title, 36f, p.tx), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (note.isNotEmpty()) Text(note, Modifier.padding(horizontal = 24.dp).baseline(82.dp), style = face(Face.Regular, 15f, p.dim), maxLines = 2)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ListRow(icon: String, title: String, sub: String, hold: (() -> Unit)? = null, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(Modifier.padding(horizontal = 20.dp).fillMaxWidth().height(68.dp).panel(p.pan, 20.dp).combinedClickable(onClick = onClick, onLongClick = hold)) {
        LineIcon(icon, 25.dp, p.cop, Modifier.align(Alignment.CenterStart).offset(x = 19.5.dp))
        Text(title, Modifier.padding(start = 64.dp, end = 16.dp).baseline(30.dp), style = face(Face.Strong, 17.5f, p.tx), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(sub, Modifier.padding(start = 64.dp, end = 16.dp).baseline(52.dp), style = face(Face.Regular, 14f, p.dim), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun EverythingScreen(state: UiState) {
    val p = LocalPalette.current
    val act = LocalActions.current
    var query by rememberSaveable { mutableStateOf("") }
    val texts = remember(state.items) { state.pages.map { it to Logic.searchText(it, state.items) } }
    val words = query.lowercase().split(' ').filter { it.isNotBlank() }
    val shown = texts.filter { (_, text) -> words.all { it in text } }.map { it.first }
    var naming by remember { mutableStateOf<Item?>(null) }
    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        ScreenTitle("Everything")
        Row(
            Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 18.dp).fillMaxWidth().height(48.dp).panel(p.pan, 24.dp).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LineIcon("search", 20.dp, p.dim)
            Box(Modifier.padding(start = 12.dp).weight(1f)) {
                if (query.isEmpty()) Text("Find anything", style = face(Face.Regular, 16f, p.dim))
                BasicTextField(query, { query = it }, Modifier.fillMaxWidth(), textStyle = face(Face.Regular, 16f, p.tx), singleLine = true, cursorBrush = SolidColor(p.cop))
            }
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(shown, key = { it.id }) { page ->
                ListRow(page.json().str("icon"), page.title, page.json().str("sub"), { naming = page }) { act.open("page:${page.id}") }
            }
            if (words.isEmpty()) {
                val has = state.pages.map { it.id }
                Walls.forEach { w ->
                    if (has.none { wallOf(it) == w }) item(key = w.page) { ListRow(if (w.kind == "watch") "tv" else "book-open", w.title, "Posters") { act.open("page:${w.page}") } }
                }
                item { ListRow("pill", "Pills", "Today and the month") { act.open("pills") } }
                if ("layovers" !in has) item { ListRow("map-pin", "Layovers", "What's worth eating or doing") { act.open("page:layovers") } }
                if ("gifts" !in has) item { ListRow("gift", "Gift ideas", "By person") { act.open("page:gifts") } }
                item { ListRow("plus", "New page", "Hold a page to rename it") { naming = Item("", "page") } }
                item {
                    val n = state.kind("parcel").count { it.json().optLong("arrived") == 0L }
                    ListRow("package", "Parcels", if (n > 0) "$n on the way" else "Nothing on the way") { act.open("parcels") }
                }
                item {
                    val waiting = state.kind("drop").count { it.dirty }
                    ListRow("notebook-pen", "Dropped", if (waiting > 0) "$waiting waiting" else "What you dropped in") { act.open("dropped") }
                }
                item { ListRow("layout-grid", "Settings", "Look, lock, sync, updates") { act.open("settings") } }
            } else if (shown.isEmpty()) {
                item { Text("Nothing by that name yet.", Modifier.padding(24.dp), style = face(Face.Regular, 15f, p.dim)) }
            }
        }
        BottomBar { DropBar("Drop anything in", state.recording) }
    }
    naming?.let { page ->
        Prompt(if (page.id.isEmpty()) "New page" else "Rename page", listOf("Name" to page.title), { naming = null }) { v ->
            act.edit { s -> if (page.id.isEmpty()) { s.page(s.newId("page"), v[0], "file-text"); Unit } else s.rename(page.id, v[0]) }
        }
    }
    }
}

/** The dusk scene drawn above a trip. */
@Composable
fun SunsetScene(modifier: Modifier) {
    Canvas(modifier.clipToBounds()) {
        scale(size.width / 412f, size.height / 300f, pivot = Offset.Zero) {
            drawRect(
                Brush.verticalGradient(0f to Color(44, 34, 48), .6f to Color(150, 78, 62), 1f to Color(244, 176, 112), startY = 0f, endY = 210f),
                size = Size(412f, 300f),
            )
            drawCircle(Color(0xFFFFE9C4), 26f, Offset(292f, 176f))
            drawPath(Path().apply { moveTo(-10f, 197f); lineTo(-10f, 170f); quadraticTo(60f, 108f, 150f, 178f); quadraticTo(180f, 196f, 214f, 197f); close() }, Color(0xFF3A2530))
            drawPath(Path().apply { moveTo(330f, 197f); quadraticTo(345f, 150f, 362f, 152f); quadraticTo(384f, 158f, 392f, 197f); close() }, Color(0xFF3A2530))
            drawRect(Brush.verticalGradient(listOf(Color(214, 136, 92), Color(24, 24, 34)), 196f, 300f), Offset(0f, 196f), Size(412f, 104f))
            listOf(50f to 204f, 38f to 213f, 54f to 224f, 28f to 236f, 40f to 249f).forEachIndexed { i, (w, y) ->
                drawRoundRect(Color(0xFFFFE9C4).copy(alpha = (200 - i * 32) / 255f), Offset(292f - w / 2, y), Size(w, 2.6f), CornerRadius(1.3f))
            }
        }
    }
}

@Composable
fun rememberPicture(name: String, maxSide: Int): ImageBitmap? {
    val dir = LocalFiles.current
    var bitmap by remember(name) { mutableStateOf<ImageBitmap?>(null) }
    val preview = androidx.compose.ui.platform.LocalInspectionMode.current
    if (preview) return remember(name) { loadPicture(dir, name, maxSide) }
    val exists = dir != null && java.io.File(dir, name).isFile
    LaunchedEffect(name, exists) { bitmap = withContext(Dispatchers.IO) { loadPicture(dir, name, maxSide) } }
    return bitmap
}

@Composable
private fun Picture(file: String, caption: String, modifier: Modifier = Modifier, ratio: Float? = null) {
    val p = LocalPalette.current
    val act = LocalActions.current
    val image = rememberPicture(file, 1600)
    Column(modifier) {
        if (image == null) {
            Box(Modifier.fillMaxWidth().aspectRatio(ratio ?: 1.5f).panel(p.pan, 20.dp), contentAlignment = Alignment.Center) {
                Text("This picture arrives with the next sync", style = face(Face.Regular, 14f, p.dim), textAlign = TextAlign.Center)
            }
        } else {
            Image(
                image, caption,
                Modifier.fillMaxWidth().aspectRatio(ratio ?: (image.width.toFloat() / image.height)).clip(RoundedCornerShape(20.dp)).clickable { act.open("picture:$file") },
                contentScale = if (ratio == null) ContentScale.FillWidth else ContentScale.Crop,
            )
        }
        if (caption.isNotEmpty()) Text(caption, Modifier.padding(start = 6.dp, top = 12.dp), style = face(Face.Strong, 16.5f, p.tx))
    }
}

@Composable
fun TickRow(text: String, done: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 58.dp).panel(p.pan, 22.dp, onClick).padding(horizontal = 17.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (done) {
            Box(Modifier.size(26.dp).clip(CircleShape).background(p.ac), contentAlignment = Alignment.Center) { LineIcon("check", 17.dp, p.on, stroke = 3f) }
        } else {
            Box(Modifier.padding(1.dp).size(24.dp).border(1.8.dp, p.dim, CircleShape))
        }
        Text(text, Modifier.padding(start = 15.dp), style = face(Face.Strong, 17f, if (done) p.dim else p.tx))
    }
}

@Composable
private fun DayRow(day: JSONObject, last: Boolean) {
    val p = LocalPalette.current
    val date = runCatching { LocalDate.parse(day.str("date")) }.getOrNull()
    val num = day.str("num").ifEmpty { date?.dayOfMonth?.toString() ?: "" }
    val dow = day.str("dow").ifEmpty { date?.format(DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH)) ?: "" }
    Box(Modifier.fillMaxWidth().height(78.dp)) {
        Text(num, Modifier.padding(start = 4.dp).baseline(28.dp), style = face(Face.Title, 26f, p.tx))
        Text(dow, Modifier.padding(start = 4.dp).baseline(48.dp), style = face(Face.Regular, 13.5f, p.dim))
        Text(day.str("title"), Modifier.padding(start = 62.dp, end = 40.dp).baseline(24.dp), style = face(Face.Strong, 17.5f, p.tx), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(day.str("sub"), Modifier.padding(start = 62.dp, end = 40.dp).baseline(46.dp), style = face(Face.Regular, 14.5f, p.dim), maxLines = 1, overflow = TextOverflow.Ellipsis)
        LineIcon(day.str("icon"), 23.dp, p.cop, Modifier.align(Alignment.TopEnd).offset(x = (-6.5).dp, y = 14.dp))
        if (!last) Box(Modifier.align(Alignment.BottomStart).padding(start = 62.dp).offset(y = (-13).dp).fillMaxWidth().height(1.dp).background(p.line))
    }
}

/** A dialog asked for while editing. */
private class Edit(val title: String, val fields: List<Pair<String, String>>, val delete: (() -> Unit)?, val save: (List<String>) -> Unit)

@Composable
private fun Arrow(icon: String, onClick: () -> Unit) {
    Box(Modifier.size(36.dp).clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) { LineIcon(icon, 20.dp, LocalPalette.current.dim) }
}

/** One block. Types this version does not know are skipped. With [ask] set, tapping edits. */
@Composable
private fun Block(block: Item, ask: ((Edit) -> Unit)? = null, gone: (Item) -> Unit = {}) {
    val p = LocalPalette.current
    val act = LocalActions.current
    val body = block.json()
    val type = body.str("type")
    fun change(f: (JSONObject) -> Unit) = act.edit { it.update(block.id) { o -> f(o) } }
    val drop = { act.edit { it.remove(block.id) }; gone(block) }
    fun words(title: String, key: String) = ask?.invoke(Edit(title, listOf(title to body.str(key)), drop) { v -> change { it.put(key, v[0]) } })
    fun tap(run: () -> Unit) = if (ask != null) Modifier.clickable(onClick = run) else Modifier
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (ask != null) Text("Delete", Modifier.align(Alignment.End).clickable(onClick = drop).padding(4.dp), style = face(Face.Strong, 13.5f, p.cop))
        when (type) {
            "heading" -> Text(body.str("text").ifEmpty { block.title }, Modifier.padding(top = 6.dp).then(tap { words("Heading", "text") }), style = face(Face.Strong, 20f, p.tx))
            "text" -> Text(body.str("text"), tap { words("Text", "text") }, style = face(Face.Regular, 17f, p.tx, 26.5f))
            "picture" -> {
                Picture(body.str("file"), body.str("caption"))
                if (ask != null) Text("Change the caption", tap { ask(Edit("Caption", listOf("Caption" to body.str("caption")), drop) { v -> change { it.put("caption", v[0]) } }) }.padding(4.dp), style = face(Face.Regular, 14f, p.dim))
            }
            "ticks" -> {
                if (block.title.isNotEmpty()) Text(block.title, style = face(Face.Strong, 15f, p.cop))
                val lines = body.optJSONArray("lines").objects()
                lines.forEachIndexed { i, line ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            TickRow(line.str("text"), line.optBoolean("done")) {
                                if (ask == null) act.tick(block.id, line.str("id"))
                                else ask(Edit("Line", listOf("Line" to line.str("text")), { change { Edits.drop(it, "lines", i) }; gone(block) }) { v -> change { Edits.change(it, "lines", i, mapOf("text" to v[0])) } })
                            }
                        }
                        if (ask != null) {
                            Arrow("chevron-up") { change { Edits.move(it, "lines", i, i - 1) } }
                            Arrow("chevron-down") { change { Edits.move(it, "lines", i, i + 1) } }
                        }
                    }
                }
            }
            "days" -> Column {
                val days = body.optJSONArray("days").objects()
                days.forEachIndexed { i, d ->
                    Box(tap {
                        ask?.invoke(Edit("Day", listOf("Title" to d.str("title"), "Details" to d.str("sub"), "Date, like 2027-01-31" to d.str("date")), { change { Edits.drop(it, "days", i) }; gone(block) }) { v ->
                            change { Edits.change(it, "days", i, mapOf("title" to v[0], "sub" to v[1], "date" to v[2])) }
                        })
                    }) { DayRow(d, i == days.lastIndex) }
                }
                if (ask != null) Text("Add a day", tap {
                    ask(Edit("Day", listOf("Title" to "", "Details" to "", "Date, like 2027-01-31" to ""), null) { v ->
                        change { Edits.put(it, "days", Edits.list(it, "days") + JSONObject().put("title", v[0]).put("sub", v[1]).put("date", v[2])) }
                    })
                }.padding(4.dp), style = face(Face.Medium, 15f, p.dim))
            }
            "pdf" -> Row(
                Modifier.fillMaxWidth().panel(p.pan, 20.dp) {
                    if (ask == null) act.openFile(body.str("file"))
                    else ask(Edit("Name", listOf("Name" to body.str("name")), drop) { v -> change { it.put("name", v[0]) } })
                }.padding(18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon("file-text", 25.dp, p.cop)
                Column(Modifier.padding(start = 16.dp)) {
                    Text(body.str("name").ifEmpty { body.str("file") }, style = face(Face.Strong, 17f, p.tx))
                    Text(if (body.str("file").endsWith(".pdf", true)) "Opens in your PDF viewer" else "Tap to open", style = face(Face.Regular, 14f, p.dim))
                }
            }
        }
    }
}

/** The quiet line at the end of every tick list. */
@Composable
private fun AddLine(block: Item) {
    val p = LocalPalette.current
    val act = LocalActions.current
    var open by remember(block.id) { mutableStateOf(false) }
    var text by remember(block.id) { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    if (!open) Text("Add a line", Modifier.clickable { open = true }.padding(horizontal = 6.dp, vertical = 4.dp), style = face(Face.Medium, 15f, p.dim))
    else {
        LaunchedEffect(Unit) { focus.requestFocus() }
        BasicTextField(
            text, { text = it }, Modifier.fillMaxWidth().focusRequester(focus).panel(p.pan, 22.dp).padding(18.dp),
            textStyle = face(Face.Strong, 17f, p.tx), cursorBrush = SolidColor(p.cop), singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = {
                val t = text.trim()
                if (t.isEmpty()) open = false else act.edit { it.addLine(block.parent, t, block = block.id) }
                text = ""
            }),
        )
    }
}

/** The blocks of a page, shown under a poster wall. */
@Composable
fun PageBlocks(state: UiState, id: String) {
    state.children(id).forEach { b -> Block(b); if (b.json().str("type") == "ticks") AddLine(b) }
}

/** [wide] is the tablet's right-hand pane, where pictures sit large in two columns. */
@Composable
fun PageScreen(state: UiState, id: String, wide: Boolean = false) {
    val p = LocalPalette.current
    wallOf(id)?.let { WallScreen(state, it, id); return }
    if (id == "gifts" || id == "layovers") { NamesScreen(state, id); return }
    val act = LocalActions.current
    var editing by rememberSaveable(id) { mutableStateOf(false) }
    var asking by remember(id) { mutableStateOf<Edit?>(null) }
    var adding by remember(id) { mutableStateOf(false) }
    var deleted by remember(id) { mutableStateOf<Item?>(null) }
    LaunchedEffect(deleted) { if (deleted != null) { delay(6000); deleted = null } }
    val page = state.item(id)
    if (page == null) {
        Column(Modifier.statusBarsPadding()) { ScreenTitle("Not here", "This page is gone.") }
        return
    }
    val body = page.json()
    val tabs = body.optJSONArray("tabs").let { a -> if (a == null) emptyList() else (0 until a.length()).map { a.optString(it) } }
    var tab by rememberSaveable(id) { mutableStateOf(tabs.firstOrNull().orEmpty()) }
    if (tab !in tabs) tab = tabs.firstOrNull().orEmpty()
    val blocks = state.children(id).filter { b ->
        val t = b.json().str("tab")
        tabs.isEmpty() || t == tab || (tab == tabs.first() && t !in tabs)
    }
    val hero = body.str("hero")
    val heroFile = body.str("hero_file")
    val days = blocks.any { it.json().str("type") == "days" }
    val grid = wide && blocks.size > 1 && blocks.all { it.json().str("type") == "picture" }
    val subtitle = body.str("subtitle")

    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            if (hero.isNotEmpty() || heroFile.isNotEmpty()) {
                Box {
                    val image = if (heroFile.isNotEmpty()) rememberPicture(heroFile, 1600) else null
                    val height = if (wide) 310.dp else 300.dp
                    if (image != null) Image(image, null, Modifier.fillMaxWidth().height(height), contentScale = ContentScale.Crop)
                    else SunsetScene(Modifier.fillMaxWidth().height(height))
                    // The sheet rides up over the scene.
                    Column(Modifier.padding(top = 262.dp).fillMaxWidth().clip(RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)).background(if (wide) p.side else p.bg)) {
                        Box(Modifier.fillMaxWidth().height(88.dp)) {
                            Text(page.title, Modifier.padding(horizontal = 24.dp).baseline(52.dp), style = face(Face.Title, 36f, p.tx), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(subtitle, Modifier.padding(horizontal = 24.dp).baseline(78.dp), style = face(Face.Regular, 16f, p.dim), maxLines = 1)
                        }
                    }
                }
            } else {
                Column(Modifier.statusBarsPadding()) {
                    ScreenTitle(page.title, subtitle.ifEmpty { body.str("sub") })
                }
            }
            if (tabs.isNotEmpty()) {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    tabs.forEach { name ->
                        Box(Modifier.height(38.dp).panel(if (name == tab) p.tx else p.pan, 19.dp) { tab = name }.padding(horizontal = 15.dp), contentAlignment = Alignment.Center) {
                            Text(name, style = face(Face.Strong, 15.5f, if (name == tab) p.bg else p.tx))
                        }
                    }
                }
            }
            Column(Modifier.padding(start = 20.dp, end = 20.dp, top = if (days) 26.dp else 18.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (blocks.isEmpty()) Text("Nothing here yet.", Modifier.padding(4.dp), style = face(Face.Regular, 16f, p.dim))
                if (grid) {
                    blocks.chunked(2).forEach { pair ->
                        Row(horizontalArrangement = Arrangement.spacedBy(20.dp), modifier = Modifier.padding(bottom = 14.dp)) {
                            pair.forEach { Picture(it.json().str("file"), it.json().str("caption"), Modifier.weight(1f), 400f / 262f) }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                } else blocks.forEach { block ->
                    Block(block, if (editing) ({ asking = it }) else null) { deleted = it }
                    if (block.json().str("type") == "ticks") AddLine(block)
                }
            }
        }
        deleted?.let { old -> UndoBar("Deleted", { act.restore(old); deleted = null }) }
        if (editing) Box(Modifier.navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 14.dp)) { BigButton("Add", true) { adding = true } }
        else Spacer(Modifier.navigationBarsPadding())
    }
    Box(Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(12.dp).size(44.dp).clip(CircleShape).background(if (editing) p.ac else p.pan2).clickable { editing = !editing }, contentAlignment = Alignment.Center) {
        LineIcon(if (editing) "check" else "pencil", 20.dp, if (editing) p.on else p.tx)
    }
    if (adding) {
        fun new(type: String, label: String) = { asking = Edit(label, listOf(label to ""), null) { v ->
            act.edit { s ->
                val body = JSONObject().put("type", type)
                if (type != "ticks") body.put("text", v[0])
                s.addBlock(id, body, tab, if (type == "ticks") v[0] else "")
            }
        } }
        Menu("Add", listOf("Text" to new("text", "Text"), "Heading" to new("heading", "Heading"), "Tick list" to new("ticks", "List name"), "Photo or file" to { act.pickFile(id, tab) })) { adding = false }
    }
    asking?.let { e -> Prompt(e.title, e.fields, { asking = null }, e.delete, e.save) }
    }
}

/** A picture at full size, with pinch to zoom; double tap resets. */
@Composable
fun PictureScreen(file: String) {
    val image = rememberPicture(file, 4096)
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .pointerInput(file) {
                detectTransformGestures { _, move, factor, _ ->
                    zoom = (zoom * factor).coerceIn(1f, 8f)
                    val x = size.width * (zoom - 1) / 2
                    val y = size.height * (zoom - 1) / 2
                    val next = pan + move
                    pan = Offset(next.x.coerceIn(-x, x), next.y.coerceIn(-y, y))
                }
            }
            .pointerInput(file) { detectTapGestures(onDoubleTap = { zoom = if (zoom > 1f) 1f else 3f; pan = Offset.Zero }) },
    ) {
        if (image != null) {
            Image(image, null, Modifier.fillMaxSize().graphicsLayer(scaleX = zoom, scaleY = zoom, translationX = pan.x, translationY = pan.y), contentScale = ContentScale.Fit)
        }
    }
}
