package com.vesper28.gargantua.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vesper28.gargantua.data.Item
import com.vesper28.gargantua.data.str
import com.vesper28.gargantua.update.UpdateState
import java.text.SimpleDateFormat
import androidx.compose.ui.window.Dialog
import com.vesper28.gargantua.data.Times
import java.time.LocalTime
import java.time.LocalDate
import java.util.Date
import java.util.Locale

private fun dayOf(i: Item): LocalDate? = runCatching { LocalDate.parse(i.json().str("date")) }.getOrNull()

@Composable
fun JournalScreen(state: UiState) {
    val p = LocalPalette.current
    val act = LocalActions.current
    val days = state.kind("journal").sortedByDescending { dayOf(it) }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        ScreenTitle("Journal")
        MoodRow(state)
        if (days.isEmpty()) {
            Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                LineIcon("feather", 32.dp, p.cop)
                Text("No days written yet", Modifier.padding(top = 16.dp), style = face(Face.Strong, 18f, p.tx))
                Text(
                    "That is fine. Say how today went, whenever you like, and it waits safely here.",
                    Modifier.padding(top = 6.dp), style = face(Face.Regular, 15f, p.dim, 22f),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        } else {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(days, key = { it.id }) { d -> ListRow("feather", d.title, dayOf(d)?.let { longDate(it) } ?: "") { act.open("day:${d.id}") } }
            }
        }
        BottomBar { DropBar("Tell me about today", state.recording, about = "journal") }
    }
}

@Composable
fun DayScreen(state: UiState, id: String) {
    val p = LocalPalette.current
    val day = state.item(id)
    val body = day?.json()
    val date = day?.let { dayOf(it) }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Box(Modifier.fillMaxWidth().height(96.dp)) {
                Text(date?.let { longDate(it) } ?: "", Modifier.padding(horizontal = 24.dp).baseline(38.dp), style = face(Face.Medium, 15f, p.dim))
                Text(day?.title ?: "Not here", Modifier.padding(horizontal = 24.dp).baseline(74.dp), style = face(Face.Title, 36f, p.tx), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (body == null) return@Column
            Text(body.str("text"), Modifier.padding(horizontal = 24.dp), style = face(Face.Regular, 18f, p.tx, 28.5f))
            if (body.str("words").isNotEmpty()) {
                Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 26.dp).fillMaxWidth().panel(p.pan, 24.dp).padding(horizontal = 22.dp, vertical = 16.dp)) {
                    Text("Your words", style = face(Face.Strong, 14f, p.cop))
                    Text(body.str("words"), Modifier.padding(top = 5.dp), style = face(Face.Medium, 18f, p.tx, 26f))
                }
            }
            if (body.str("noticed").isNotEmpty()) {
                Text("What I noticed", Modifier.padding(start = 24.dp, top = 28.dp), style = face(Face.Strong, 15f, p.cop))
                Text(body.str("noticed"), Modifier.padding(start = 24.dp, end = 24.dp, top = 8.dp), style = face(Face.Regular, 17f, p.tx, 26.5f))
            }
            val habits = state.kind("habit").filter { h ->
                val d = dayOf(h)
                date != null && d != null && !d.isAfter(date) && d.isAfter(date.minusDays(7))
            }.sortedBy { it.ord }
            if (habits.isNotEmpty() && date != null) {
                Text("This week, from what you told me", Modifier.padding(start = 24.dp, top = 30.dp, bottom = 16.dp), style = face(Face.Strong, 15f, p.cop))
                habits.map { it.json().str("name") }.distinct().forEach { name ->
                    Row(Modifier.fillMaxWidth().height(34.dp).padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(name, Modifier.weight(1f), style = face(Face.Medium, 16f, p.tx), maxLines = 1)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            (6 downTo 0).forEach { back ->
                                val on = habits.any { it.json().str("name") == name && dayOf(it) == date.minusDays(back.toLong()) && it.json().optBoolean("done") }
                                Box(Modifier.size(20.dp, 16.dp).clip(RoundedCornerShape(8.dp)).background(if (on) p.ac else p.off))
                            }
                        }
                    }
                }
            }
        }
        BottomBar { DropBar("Tell me about today", state.recording, about = "journal") }
    }
}

@Composable
fun DroppedScreen(state: UiState) {
    val p = LocalPalette.current
    val act = LocalActions.current
    val drops = state.kind("drop").sortedByDescending { it.updatedAt }
    // Delete asks for a second tap: a voice note cannot be brought back.
    var asking by remember { mutableStateOf("") }
    var moving by remember { mutableStateOf("") }
    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        ScreenTitle("Dropped", "Saved on this device at once, sent when there is signal")
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (drops.isEmpty()) item { Text("Nothing dropped yet.", Modifier.padding(24.dp), style = face(Face.Regular, 16f, p.dim)) }
            items(drops, key = { it.id }) { d ->
                val body = d.json()
                val type = body.str("type")
                val file = body.optJSONArray("files")?.optJSONObject(0)?.str("name").orEmpty()
                val icon = when (type) { "voice" -> "mic"; "image" -> "image"; "link" -> "share-2"; else -> "file-text" }
                Row(
                    Modifier.padding(horizontal = 20.dp).fillMaxWidth().panel(p.pan, 20.dp) { if (file.isNotEmpty()) act.openFile(file) }.padding(start = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LineIcon(icon, 24.dp, p.cop)
                    Column(Modifier.weight(1f).padding(start = 15.dp, top = 12.dp, bottom = 12.dp)) {
                        Text(d.title, style = face(Face.Strong, 16.5f, p.tx), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val time = SimpleDateFormat("d MMM, h:mm a", Locale.ENGLISH).format(Date(d.updatedAt))
                        Text((if (d.dirty) "Waiting" else "Sent") + " · " + time, style = face(Face.Regular, 14f, p.dim))
                    }
                    Text("Move to", Modifier.clickable { moving = d.id }.padding(vertical = 18.dp, horizontal = 6.dp), style = face(Face.Strong, 14f, p.cop))
                    Text(if (asking == d.id) "Sure?" else "Delete", Modifier.clickable { if (asking == d.id) act.delete(d.id) else asking = d.id }.padding(18.dp), style = face(Face.Strong, 14f, p.cop))
                }
            }
        }
        BottomBar { DropBar("Drop anything in", state.recording) }
    }
    state.item(moving)?.let { MoveSheet(state, it) { moving = "" } }
    }
}

@Composable
private fun Card(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.padding(horizontal = 20.dp).fillMaxWidth().panel(LocalPalette.current.pan, 20.dp).padding(18.dp), content = content)
}

@Composable
private fun Toggle(title: String, sub: String, on: Boolean, set: (Boolean) -> Unit) {
    val p = LocalPalette.current
    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(title, style = face(Face.Strong, 16.5f, p.tx))
                Text(sub, style = face(Face.Regular, 14f, p.dim))
            }
            Switch(on, set, colors = SwitchDefaults.colors(
                checkedThumbColor = p.on, checkedTrackColor = p.ac, uncheckedThumbColor = p.dim,
                uncheckedTrackColor = p.pan, uncheckedBorderColor = p.dim,
            ))
        }
    }
}

@Composable
private fun Button(text: String, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(Modifier.padding(top = 12.dp).height(40.dp).panel(p.ac, 20.dp, onClick).padding(horizontal = 18.dp), contentAlignment = Alignment.Center) {
        Text(text, style = face(Face.Strong, 15f, p.on))
    }
}

@Composable
fun SettingsScreen(state: UiState) {
    val p = LocalPalette.current
    val act = LocalActions.current
    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ScreenTitle("Settings")
        if (state.message.isNotEmpty()) Text(state.message, Modifier.padding(horizontal = 24.dp), style = face(Face.Medium, 14f, p.cop))
        Card {
            Text("Theme", style = face(Face.Strong, 16.5f, p.tx))
            Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("dark" to "Dark", "light" to "Light", "system" to "Follow phone").forEach { (key, label) ->
                    Box(Modifier.height(38.dp).panel(if (state.theme == key) p.tx else p.bg, 19.dp) { act.setTheme(key) }.padding(horizontal = 15.dp), contentAlignment = Alignment.Center) {
                        Text(label, style = face(Face.Strong, 14f, if (state.theme == key) p.bg else p.tx))
                    }
                }
            }
        }
        Toggle("Hole movement", "A slow shimmer on Home", state.holeMoves, act::setHoleMoves)
        Toggle("Fingerprint lock", "Ask before opening", state.lock, act::setLock)
        Text("Reminders", Modifier.padding(start = 24.dp, top = 8.dp), style = face(Face.Strong, 15f, p.cop))
        Toggle("Ring on this device", "Off on a tablet, so both don't ring", state.ring.here, act::setRingHere)
        SleepCard(state)
        SettingRow("Sound", state.ring.sound, "Change") { act.pickSound() }
        SettingRow("Notifications", if (state.ring.notify) "Allowed" else "Missing: nothing can alert you", "Open") { act.allow("notify") }
        SettingRow("Full screen", if (state.ring.fullScreen) "Allowed" else "Missing: Keep ringing shows only an alert", "Open") { act.allow("full") }
        SettingRow("Battery", if (state.ring.battery) "Unrestricted" else "Optimised: alerts may be late", "Open") { act.allow("battery") }
        SettingRow("Test", "Rings like a Keep ringing one", "Test in 10 seconds") { act.testRing() }
        Card {
            Text("Sync", style = face(Face.Strong, 16.5f, p.tx))
            val s = state.sync
            val status = when {
                !s.approved && s.code.isNotEmpty() -> "Waiting for approval. Pairing code: ${s.code}"
                !s.approved -> "Not set up yet. Everything stays on this device."
                s.lastSync == 0L -> "Approved, not synced yet"
                else -> "Last sync " + SimpleDateFormat("d MMM, h:mm a", Locale.ENGLISH).format(Date(s.lastSync))
            }
            Text(status, style = face(Face.Regular, 14f, p.dim))
            Button("Sync now") { act.syncNow() }
        }
        Card {
            Text("Gargantua ${state.version}", style = face(Face.Strong, 16.5f, p.tx))
            when (val u = state.update) {
                UpdateState.Idle -> Button("Check for update") { act.checkUpdate() }
                UpdateState.Checking -> Text("Checking…", style = face(Face.Regular, 14f, p.dim))
                UpdateState.UpToDate -> Text("This is the latest version.", style = face(Face.Regular, 14f, p.dim))
                is UpdateState.Available -> Button("Install ${u.info.versionName}") { act.installUpdate() }
                is UpdateState.Downloading -> Text("Downloading ${(u.progress * 100).toInt()}%", style = face(Face.Regular, 14f, p.dim))
                is UpdateState.Failed -> {
                    Text(u.message, style = face(Face.Regular, 14f, p.dim))
                    Button("Try again") { act.checkUpdate() }
                }
            }
        }
        if (state.crash.isNotEmpty()) Card {
            Text("Last crash", style = face(Face.Strong, 16.5f, p.tx))
            Text(state.crash, style = face(Face.Regular, 12.5f, p.dim), maxLines = 6, overflow = TextOverflow.Ellipsis)
            Button("Copy") { act.copy(state.crash) }
        }
        Card {
            Text("Export everything", style = face(Face.Strong, 16.5f, p.tx))
            Text("A zip with all items and files", style = face(Face.Regular, 14f, p.dim))
            Button("Export") { act.export() }
        }
        Text("by Vesper28", Modifier.align(Alignment.CenterHorizontally).clickable { act.website() }.padding(20.dp), style = face(Face.Medium, 13f, p.dim))
    }
}

@Composable
private fun SettingRow(title: String, sub: String, button: String, onClick: () -> Unit) {
    val p = LocalPalette.current
    Card {
        Text(title, style = face(Face.Strong, 16.5f, p.tx))
        Text(sub, style = face(Face.Regular, 14f, p.dim))
        Button(button, onClick)
    }
}

@Composable
private fun SleepCard(state: UiState) {
    val p = LocalPalette.current
    val act = LocalActions.current
    // Which end is being set: 0 neither, 1 the start, 2 the end.
    var editing by remember { mutableIntStateOf(0) }
    fun time(m: Int) = LocalTime.of(m / 60 % 24, m % 60)
    val from = Times.clock(time(state.ring.sleepFrom), state.h24)
    val to = Times.clock(time(state.ring.sleepTo), state.h24)
    Card {
        Text("Sleep hours", style = face(Face.Strong, 16.5f, p.tx))
        Text("Alerts wait until these end", style = face(Face.Regular, 14f, p.dim))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button("From $from") { editing = 1 }
            Button("To $to") { editing = 2 }
        }
    }
    if (editing != 0) {
        var value by remember { mutableStateOf(time(if (editing == 1) state.ring.sleepFrom else state.ring.sleepTo)) }
        Dialog({ editing = 0 }) {
            Column(Modifier.panel(p.pan, 24.dp).padding(vertical = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                TimeWheel(value, state.h24) { value = it }
                Button("Set") {
                    val m = value.hour * 60 + value.minute
                    if (editing == 1) act.setSleep(m, state.ring.sleepTo) else act.setSleep(state.ring.sleepFrom, m)
                    editing = 0
                }
            }
        }
    }
}
