package com.vesper28.gargantua.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vesper28.gargantua.data.Logic
import com.vesper28.gargantua.data.str
import com.vesper28.gargantua.data.showPairing
import com.vesper28.gargantua.update.UpdateState
import java.time.format.DateTimeFormatter
import java.util.Locale

fun longDate(d: java.time.LocalDate): String = d.format(DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.ENGLISH))

/** The drawing is 892 tall with a 40 status bar: every y below is the drawn y minus 40. */
@Composable
fun HomeScreen(state: UiState, focus: FocusRequester? = null) {
    val p = LocalPalette.current
    val act = LocalActions.current
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding()) {
            BoxWithConstraints(Modifier.fillMaxWidth().height(804.dp)) {
                val scale = (maxWidth / 412.dp).coerceAtMost(1.25f)
                val holeW = 660.dp * scale
                // Centre at (206, 286); the disc sits 45.1% down the picture.
                Box(Modifier.fillMaxWidth().offset(y = 246.dp - holeW * (910f / 1240f) * 0.451f), contentAlignment = Alignment.TopCenter) {
                    Hole(holeW, state.holeMoves)
                }
                Text(longDate(state.today), Modifier.padding(horizontal = 24.dp).baseline(38.dp), style = face(Face.Medium, 15f, p.dim))
                Text(
                    Logic.headline(state.items, state.today), Modifier.padding(horizontal = 24.dp).baseline(70.dp),
                    style = face(Face.Title, 29f, p.tx), maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (state.update is UpdateState.Available) {
                    Text(
                        "Update ${state.update.info.versionName} is ready. Tap to install.",
                        Modifier.padding(horizontal = 24.dp).offset(y = 82.dp).clickable { act.open("settings") },
                        style = face(Face.Strong, 14f, p.cop),
                    )
                }

                if (showPairing(state.sync)) PairingCard(state.sync.code, Modifier.offset(y = 112.dp).padding(horizontal = 20.dp))

                Text("Coming up", Modifier.padding(horizontal = 24.dp).baseline(430.dp), style = face(Face.Strong, 15f, p.cop))
                val coming = Logic.coming(state.items, state.today)
                if (coming.isEmpty()) {
                    Text("Nothing yet", Modifier.padding(horizontal = 24.dp).baseline(472.dp), style = face(Face.Title, 26f, p.dim))
                    Text("Dates show up here after a sync", Modifier.padding(horizontal = 24.dp).baseline(496.dp), style = face(Face.Medium, 15f, p.dim))
                }
                Row(Modifier.padding(start = 24.dp).width(maxWidth - 40.dp)) {
                    repeat(3) { i ->
                        Box(Modifier.weight(1f).height(510.dp)) {
                            val c = coming.getOrNull(i) ?: return@Box
                            Row {
                                Text(c.big, Modifier.alignByBaseline().baseline(472.dp), style = face(Face.Title, 34f, p.tx), maxLines = 1)
                                if (c.unit.isNotEmpty()) Text(" ${c.unit}", Modifier.baseline(472.dp), style = face(Face.Regular, 14f, p.dim))
                            }
                            Text(c.name, Modifier.padding(end = 8.dp).baseline(496.dp), style = face(Face.Medium, 15f, p.dim), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }

                val today = state.kind("today").maxByOrNull { it.updatedAt }
                val dismissed = today?.json()?.str("not_today") == state.today.toString()
                Box(Modifier.offset(y = 526.dp).padding(horizontal = 20.dp).fillMaxWidth().height(96.dp).panel(p.pan, 24.dp)) {
                    Text("One thing for today", Modifier.padding(start = 22.dp).baseline(30.dp), style = face(Face.Medium, 14f, p.dim))
                    val show = today != null && !dismissed
                    Text(
                        if (show) today!!.title else "Nothing for today",
                        Modifier.padding(start = 22.dp, end = if (show) 108.dp else 22.dp).baseline(57.dp),
                        style = face(Face.Strong, 20f, p.tx), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        if (show) today!!.json().str("sub") else "That is allowed",
                        Modifier.padding(start = 22.dp).baseline(78.dp), style = face(Face.Regular, 14f, p.dim), maxLines = 1,
                    )
                    if (show) {
                        Text(
                            "Not today",
                            Modifier.align(Alignment.CenterEnd).clickable { act.notToday(today!!.id) }.padding(horizontal = 22.dp, vertical = 16.dp),
                            style = face(Face.Strong, 14.5f, p.cop),
                        )
                    }
                }

                Row(Modifier.offset(y = 634.dp).padding(horizontal = 20.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(Triple("Everything", "layout-grid", "everything"), Triple("Reminders", "bell", "reminders"), Triple("Journal", "feather", "journal"))
                        .forEach { (name, icon, route) ->
                            Box(Modifier.weight(1f).height(96.dp).panel(p.pan, 24.dp) { act.open(route) }) {
                                LineIcon(icon, 24.dp, p.tx, Modifier.offset(17.dp, 19.dp))
                                Text(name, Modifier.padding(start = 17.dp).baseline(76.dp), style = face(Face.Strong, 15f, p.tx), maxLines = 1)
                            }
                        }
                }
            }
        }
        BottomBar(Modifier.align(Alignment.BottomCenter)) { DropBar("Drop anything in", state.recording, focus = focus) }
    }
}

/** Keeps the drop bar where drawn, above the gesture bar and the keyboard. */
@Composable
fun BottomBar(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    // Whichever is tallest: the keyboard, the gesture bar, or the drawn 24 margin.
    val insets = WindowInsets.ime.add(WindowInsets(bottom = 8.dp)).union(WindowInsets.navigationBars).union(WindowInsets(bottom = 24.dp))
    Box(modifier.fillMaxWidth().windowInsetsPadding(insets).padding(start = 20.dp, end = 20.dp, top = 8.dp)) { content() }
}

@Composable
fun PairingCard(code: String, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Column(modifier.fillMaxWidth().panel(p.pan, 24.dp).padding(horizontal = 22.dp, vertical = 14.dp)) {
        Text("Pairing code", style = face(Face.Medium, 14f, p.dim))
        Text(code, style = face(Face.Title, 26f, p.tx))
        Text("Send this to Claude", style = face(Face.Regular, 14f, p.cop))
    }
}
