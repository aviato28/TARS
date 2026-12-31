package com.vesper28.gargantua.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vesper28.gargantua.data.Item
import com.vesper28.gargantua.data.objects
import com.vesper28.gargantua.data.str
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val stages = listOf("Shipped", "On its way", "Out for delivery", "Delivered")

private fun Item.stage() = json().optInt("stage", 1).coerceIn(1, 4)

/** When it comes, in a word. */
fun parcelWhen(i: Item, today: LocalDate): String {
    val eta = runCatching { LocalDate.parse(i.json().str("eta")) }.getOrNull()
    return when {
        i.stage() == 4 -> "Delivered"
        i.stage() == 3 || eta == today -> "Today"
        eta == today.plusDays(1) -> "Tomorrow"
        eta != null && eta.isAfter(today) -> eta.format(DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH))
        else -> stages[i.stage() - 1]
    }
}

@Composable
private fun Stages(n: Int, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        repeat(4) { Box(Modifier.weight(1f).height(6.dp).background(if (it < n) p.ac else p.line, CircleShape)) }
    }
}

@Composable
private fun ParcelCard(i: Item, today: LocalDate, open: () -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.padding(horizontal = 20.dp).fillMaxWidth().panel(p.pan, 24.dp, open).padding(start = 17.dp, end = 20.dp, top = 15.dp, bottom = 24.dp)) {
        LineIcon(if (i.stage() == 3) "truck" else "package", 25.dp, p.cop, Modifier.padding(top = 10.dp))
        Column(Modifier.weight(1f).padding(start = 18.dp)) {
            Row {
                Text(i.title, Modifier.weight(1f), style = face(Face.Strong, 18f, p.tx), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(parcelWhen(i, today), Modifier.padding(start = 8.dp), style = face(Face.Strong, 15f, if (i.stage() == 3) p.ac else p.tx))
            }
            Text(i.json().str("status").ifEmpty { stages[i.stage() - 1] }, style = face(Face.Regular, 14.5f, p.dim), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Stages(i.stage(), Modifier.padding(top = 16.dp))
        }
    }
}

@Composable
fun ParcelsScreen(state: UiState) {
    val p = LocalPalette.current
    val act = LocalActions.current
    val all = state.kind("parcel")
    val coming = all.filter { it.json().optLong("arrived") == 0L }.sortedWith(compareByDescending<Item> { it.stage() }.thenBy { it.json().str("eta") })
    val arrived = all.filter { val a = it.json().optLong("arrived"); a > 0 && a > state.now - 14 * 86_400_000L }.sortedByDescending { it.json().optLong("arrived") }
    val updated = all.maxOfOrNull { it.json().optLong("updated") } ?: 0
    val note = if (coming.isEmpty()) "" else "${coming.size} on the way." + if (updated == 0L) "" else
        " Updated " + java.text.SimpleDateFormat(if (state.h24) "HH:mm" else "h:mm a", Locale.ENGLISH).format(java.util.Date(updated))
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        ScreenTitle("Parcels", note)
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (coming.isEmpty()) item { Text("Nothing on the way", Modifier.padding(horizontal = 24.dp, vertical = 12.dp), style = face(Face.Regular, 17f, p.dim)) }
            items(coming, key = { it.id }) { ParcelCard(it, state.today) { act.open("parcel:${it.id}") } }
            item {
                Text("Arrived", Modifier.padding(start = 28.dp, top = 10.dp), style = face(Face.Strong, 15f, p.cop))
            }
            if (arrived.isEmpty()) item {
                Box(Modifier.padding(horizontal = 20.dp).fillMaxWidth().height(68.dp).panel(p.pan, 22.dp).padding(start = 22.dp), contentAlignment = Alignment.CenterStart) {
                    Text("Nothing yet", style = face(Face.Medium, 16f, p.dim))
                }
            }
            items(arrived, key = { it.id }) { ListRow("package", it.title, "Arrived") { act.open("parcel:${it.id}") } }
            item { Text("I add these from your shipping emails", Modifier.fillMaxWidth().padding(12.dp), style = face(Face.Regular, 14f, p.dim), textAlign = TextAlign.Center) }
        }
        BottomBar { DropBar("Drop anything in", state.recording) }
    }
}

private data class Step(val title: String, val sub: String, val rank: Int)

@Composable
private fun SmallButton(icon: String, text: String, modifier: Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current
    Row(modifier.height(56.dp).panel(p.pan2, 28.dp, onClick), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        LineIcon(icon, 20.dp, p.tx)
        Text(text, Modifier.padding(start = 8.dp), style = face(Face.Strong, 16f, p.tx))
    }
}

@Composable
fun ParcelScreen(state: UiState, id: String) {
    val p = LocalPalette.current
    val act = LocalActions.current
    val item = state.item(id)
    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 20.dp)) {
        Box(Modifier.padding(start = 12.dp, top = 16.dp).size(44.dp).clip(CircleShape).clickable { act.back() }, contentAlignment = Alignment.Center) {
            LineIcon("chevron-left", 26.dp, p.tx)
        }
        if (item == null) {
            Text("Not here", Modifier.padding(24.dp), style = face(Face.Title, 34f, p.tx))
            return@Column
        }
        val body = item.json()
        val stage = item.stage()
        Text(item.title, Modifier.padding(start = 24.dp, end = 24.dp, top = 10.dp), style = face(Face.Title, 34f, p.tx))
        if (body.str("sub").isNotEmpty()) Text(body.str("sub"), Modifier.padding(horizontal = 24.dp), style = face(Face.Regular, 15f, p.dim))
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp).fillMaxWidth().panel(p.pan, 24.dp).padding(22.dp)) {
            Row {
                Column(Modifier.weight(1f)) {
                    val arrived = body.optLong("arrived") > 0
                    Text(if (arrived || stage == 4) "It’s" else "Arriving", style = face(Face.Medium, 14.5f, p.dim))
                    Text(if (arrived) "Here" else parcelWhen(item, state.today), style = face(Face.Title, 30f, p.tx))
                }
                LineIcon("package", 34.dp, p.cop, stroke = 1.5f)
            }
            Stages(stage, Modifier.padding(top = 14.dp))
        }
        // The four stages always show, latest on top; anything else in the steps happened before them.
        val given = body.optJSONArray("steps").objects()
        val named = (3 downTo 0).map { n ->
            Step(stages[n], given.firstOrNull { it.str("title").equals(stages[n], true) }?.str("sub").orEmpty(), n + 1)
        }
        val steps = named + given.filter { g -> stages.none { it.equals(g.str("title"), true) } }.map { Step(it.str("title"), it.str("sub"), 0) }
        Column(Modifier.padding(top = 30.dp)) {
            steps.forEachIndexed { i, s ->
                val done = s.rank <= stage
                Row(Modifier.padding(start = 33.dp, end = 24.dp).height(IntrinsicSize.Min)) {
                    Column(Modifier.width(22.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                            if (done) Box(Modifier.size(if (s.rank == stage) 18.dp else 14.dp).background(p.ac, CircleShape))
                            else Box(Modifier.size(15.dp).border(1.8.dp, p.dim.copy(alpha = .63f), CircleShape))
                        }
                        if (i < steps.lastIndex) Box(Modifier.width(2.dp).weight(1f).background(if (done) p.ac else p.line))
                    }
                    Column(Modifier.padding(start = 17.dp).heightIn(min = 66.dp)) {
                        Text(s.title, style = face(Face.Strong, 17f, if (done) p.tx else p.dim))
                        if (s.sub.isNotEmpty()) Text(s.sub, style = face(Face.Regular, 14.5f, p.dim))
                    }
                }
            }
        }
        val number = body.str("number")
        val url = body.str("url")
        if (number.isNotEmpty() || url.isNotEmpty()) Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (number.isNotEmpty()) SmallButton("copy", "Copy number", Modifier.weight(1f)) { act.copy(number) }
            if (url.isNotEmpty()) SmallButton("external-link", "Track it", Modifier.weight(1f)) { act.openLink(url) }
        }
        if (body.optLong("arrived") == 0L) {
            Box(Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp).fillMaxWidth().height(56.dp).panel(p.ac, 28.dp) { act.arrive(id) }, contentAlignment = Alignment.Center) {
                Text("It’s here", style = face(Face.Strong, 17.5f, p.on))
            }
        }
    }
}
