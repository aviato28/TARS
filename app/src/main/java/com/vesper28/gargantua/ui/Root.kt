package com.vesper28.gargantua.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vesper28.gargantua.data.Logic
import com.vesper28.gargantua.data.str
import com.vesper28.gargantua.data.showPairing

@Composable
fun GargantuaTheme(dark: Boolean, content: @Composable () -> Unit) {
    val p = if (dark) DarkPalette else LightPalette
    val scheme = if (dark) darkColorScheme(primary = p.ac, background = p.bg, surface = p.bg, onSurface = p.tx)
    else lightColorScheme(primary = p.ac, background = p.bg, surface = p.bg, onSurface = p.tx)
    CompositionLocalProvider(LocalPalette provides p) { MaterialTheme(colorScheme = scheme, content = content) }
}

@Composable
fun Screen(state: UiState, route: String, wide: Boolean = false, focus: FocusRequester? = null) {
    val arg = route.substringAfter(':', "")
    when (route.substringBefore(':')) {
        "everything" -> EverythingScreen(state)
        "page" -> PageScreen(state, arg, wide)
        "picture" -> PictureScreen(arg)
        "journal" -> JournalScreen(state)
        "day" -> DayScreen(state, arg)
        "dropped" -> DroppedScreen(state)
        "reminders" -> RemindersScreen(state)
        "parcels" -> ParcelsScreen(state)
        "parcel" -> ParcelScreen(state, arg)
        "settings" -> SettingsScreen(state)
        else -> HomeScreen(state, focus)
    }
}

/** Phone: one screen. Tablet: the list on the left, the page on the right. */
@Composable
fun Root(state: UiState, route: String, focus: FocusRequester? = null) {
    val p = LocalPalette.current
    BoxWithConstraints(Modifier.fillMaxSize().background(p.bg)) {
        if (maxWidth < 700.dp || route.startsWith("picture:")) {
            // Keeps screens with their own tabs and scroll position apart.
            key(route) { Screen(state, route, focus = focus) }
        } else {
            val side = if (maxWidth < 900.dp) 320.dp else 380.dp
            val right = if (route == "home") state.pages.firstOrNull()?.let { "page:${it.id}" } ?: "journal" else route
            Row(Modifier.fillMaxSize()) {
                SidePane(state, right, Modifier.width(side).fillMaxHeight(), focus)
                Box(Modifier.weight(1f).fillMaxHeight().background(p.side)) { key(right) { Screen(state, right, wide = true) } }
            }
        }
    }
}

@Composable
private fun SidePane(state: UiState, selected: String, modifier: Modifier, focus: FocusRequester?) {
    val p = LocalPalette.current
    val act = LocalActions.current
    Column(modifier.statusBarsPadding()) {
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val tall = maxHeight > 560.dp
            Column {
                Box(Modifier.fillMaxWidth().height(if (tall) 318.dp else 80.dp).clipToBounds()) {
                    if (tall) {
                        val w = 470.dp
                        Box(Modifier.fillMaxWidth().offset(y = 196.dp - w * (910f / 1240f) * 0.451f), contentAlignment = Alignment.TopCenter) {
                            Hole(w, state.holeMoves)
                        }
                    }
                    Text(Logic.headline(state.items, state.today), Modifier.padding(horizontal = 28.dp).baseline(56.dp), style = face(Face.Title, 26f, p.tx), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                val rows = listOf(Triple("Reminders", "bell", "reminders"), Triple("Journal", "feather", "journal")) +
                    state.pages.map { Triple(it.title, it.json().str("icon"), "page:${it.id}") } +
                    listOf(Triple("Dropped", "notebook-pen", "dropped"), Triple("Everything", "search", "everything"), Triple("Settings", "layout-grid", "settings"))
                LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(rows, key = { it.third }) { (name, icon, route) ->
                        val on = selected == route || (route == "journal" && selected.startsWith("day:"))
                        Row(
                            Modifier.fillMaxWidth().height(48.dp).panel(if (on) p.pan2 else androidx.compose.ui.graphics.Color.Transparent, 18.dp) { act.open(route) }.padding(start = 19.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            LineIcon(icon, 22.dp, p.cop)
                            Text(name, Modifier.padding(start = 17.dp), style = face(Face.Strong, 17f, p.tx), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        if (showPairing(state.sync)) PairingCard(state.sync.code, Modifier.padding(horizontal = 16.dp))
        Box(Modifier.imePadding().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp)) {
            DropBar("Drop anything in", state.recording, focus = focus)
        }
    }
}
