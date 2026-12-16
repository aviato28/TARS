package app.tars

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.tars.data.*
import app.tars.update.UpdateState
import app.tars.update.UpdateViewModel
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.*

private val Teal = Color(0xFF2DD4BF)
private val Bg = Color(0xFF0E1214)
private val Card = Color(0xFF1B2226)
private val Dim = Color(0xFF8A9BA3)

class MainActivity : ComponentActivity() {
    private val updates: UpdateViewModel by viewModels()
    private var jotTick by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        updates.check(quiet = true)
        val repo = Repo(this)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Teal, onPrimary = Bg, background = Bg, surface = Card,
                onSurface = Color(0xFFE6EEF0), onBackground = Color(0xFFE6EEF0))) {
                Surface(Modifier.fillMaxSize(), color = Bg) { Home(repo, updates, jotTick) }
            }
        }
    }

    // Widget "+ jot" while already open: refocus the box.
    override fun onNewIntent(intent: android.content.Intent) { super.onNewIntent(intent); jotTick++ }
}

@Composable
private fun Home(repo: Repo, updates: UpdateViewModel, jotTick: Int) {
    val scope = rememberCoroutineScope()
    val notes by repo.dao.notes().collectAsState(emptyList())
    val since = remember { startOfToday() }
    val water by repo.dao.sumSince("water", since).collectAsState(0)
    val coffee by repo.dao.sumSince("coffee", since).collectAsState(0)
    var text by remember { mutableStateOf("") }
    var showSettings by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(jotTick, showSettings) { if (!showSettings) focus.requestFocus() }

    if (showSettings) { SettingsScreen(updates) { showSettings = false }; return }

    val upd by updates.state.collectAsStateWithLifecycle()
    fun save() { val t = text; text = ""; scope.launch { repo.jot(t) } }

    Column(Modifier.fillMaxSize().statusBarsPadding().imePadding().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("TARS", color = Teal, fontSize = 20.sp, style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.weight(1f))
            IconButton({ showSettings = true }) { Icon(Icons.Filled.Settings, "Settings", tint = Dim) }
        }
        (upd as? UpdateState.Available)?.let { a ->
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).background(Card, RoundedCornerShape(14.dp))
                .padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Update ${a.info.versionName} available", Modifier.weight(1f))
                TextButton({ updates.install(a.info) }) { Text("Install", color = Teal) }
            }
        }
        OutlinedTextField(
            value = text, onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp).focusRequester(focus),
            placeholder = { Text("Jot something…", color = Dim) },
            shape = RoundedCornerShape(20.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Teal, unfocusedBorderColor = Card,
                focusedContainerColor = Card, unfocusedContainerColor = Card, cursorColor = Teal),
        )
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            QuickChip("💧 +250 · $water ml") { scope.launch { repo.water() } }
            Spacer(Modifier.width(6.dp))
            QuickChip("☕ +1 · $coffee") { scope.launch { repo.coffee() } }
            Spacer(Modifier.weight(1f))
            Button({ save() }, enabled = text.isNotBlank(), shape = CircleShape) { Text("Save") }
        }
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MOODS.forEachIndexed { i, face ->
                Box(Modifier.weight(1f).height(40.dp).background(Card, CircleShape)
                    .clickable { scope.launch { repo.mood(i + 1) } }, contentAlignment = Alignment.Center) {
                    Text(face, fontSize = 20.sp)
                }
            }
        }
        Text("Inbox · ${notes.size}", color = Dim, fontSize = 12.sp, modifier = Modifier.padding(vertical = 4.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(notes, key = { it.id }) { n ->
                Row(Modifier.fillMaxWidth().background(Card, RoundedCornerShape(14.dp)).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(n.text)
                        Text(SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(Date(n.createdAt)),
                            color = Dim, fontSize = 11.sp)
                    }
                    IconButton({ scope.launch { repo.deleteNote(n.id) } }) {
                        Icon(Icons.Filled.Check, "Done", tint = Teal)
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickChip(label: String, onClick: () -> Unit) {
    Box(Modifier.height(40.dp).background(Card, CircleShape).clickable(onClick = onClick).padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center) { Text(label, fontSize = 13.sp) }
}

@Composable
private fun SettingsScreen(updates: UpdateViewModel, onBack: () -> Unit) {
    val s by updates.state.collectAsStateWithLifecycle()
    androidx.activity.compose.BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().statusBarsPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Settings", color = Teal, fontSize = 20.sp)
        Text("Version ${updates.currentVersion}", color = Dim)
        Text(when (val st = s) {
            UpdateState.Checking -> "Checking…"
            UpdateState.UpToDate -> "You're up to date"
            is UpdateState.Available -> "Update ${st.info.versionName} available"
            is UpdateState.Downloading -> "Downloading ${(st.progress * 100).toInt()}%"
            is UpdateState.Failed -> st.message
            UpdateState.Idle -> ""
        })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ updates.check() }) { Text("Check for update") }
            (s as? UpdateState.Available)?.let { a -> Button({ updates.install(a.info) }) { Text("Install") } }
        }
        TextButton(onBack) { Text("Back", color = Teal) }
    }
}
