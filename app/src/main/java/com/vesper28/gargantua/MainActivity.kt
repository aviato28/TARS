package com.vesper28.gargantua

import android.Manifest
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.media.RingtoneManager
import android.os.PowerManager
import android.provider.Settings
import android.speech.RecognizerIntent
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.vesper28.gargantua.alarm.Alarms
import com.vesper28.gargantua.alarm.Ringing
import com.vesper28.gargantua.data.Item
import com.vesper28.gargantua.data.Rem
import com.vesper28.gargantua.data.showPairing
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.vesper28.gargantua.data.Logic
import com.vesper28.gargantua.data.Filed
import com.vesper28.gargantua.data.Filing
import org.json.JSONObject
import com.vesper28.gargantua.data.Store
import com.vesper28.gargantua.sync.Sync
import com.vesper28.gargantua.sync.SyncWorker
import com.vesper28.gargantua.ui.*
import com.vesper28.gargantua.update.UpdateState
import com.vesper28.gargantua.update.UpdateViewModel
import com.vesper28.gargantua.widget.refreshWidget
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.time.LocalDate

const val EXTRA_FOCUS = "focus_drop"
/** A reminder or parcel to open, or "" for the list. */
const val EXTRA_REMINDER = "open_item"
const val EXTRA_NEW = "new_reminder"

class MainActivity : FragmentActivity(), Actions {
    private val updates: UpdateViewModel by viewModels()
    private lateinit var store: Store
    private val prefs by lazy { getSharedPreferences("app", Context.MODE_PRIVATE) }

    private var routes by mutableStateOf(listOf("home"))
    private var themeName by mutableStateOf("dark")
    private var holeOn by mutableStateOf(true)
    private var lockOn by mutableStateOf(false)
    private var locked by mutableStateOf(false)
    private var message by mutableStateOf("")
    private var today by mutableStateOf(LocalDate.now())
    private var recording by mutableStateOf<Int?>(null)
    private var recorder: MediaRecorder? = null
    private var recordingFile: File? = null
    private var recordingAbout = ""
    private var ticker: Job? = null
    private var focusTick by mutableIntStateOf(0)
    private var prompting = false
    private var draft by mutableStateOf<Draft?>(null)
    private var filed by mutableStateOf("")
    private var moving by mutableStateOf("")
    private var takeBack: (suspend () -> Unit)? = null
    private var filedDrop: Item? = null
    private var filedTimer: Job? = null
    private var hearing: ((String) -> Unit)? = null
    private var pickInto = "" to ""
    private var seen by mutableStateOf(emptySet<String>())
    private var crash by mutableStateOf("")

    private val pick = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val (page, tab) = pickInto
        if (uri != null) lifecycleScope.launch {
            val kept = store.keep(uri) ?: return@launch toast("Couldn't read that file.")
            store.addBlock(page, store.fileBlock(kept.first, kept.second, kept.third), tab)
        }
    }
    private var ring by mutableStateOf(RingSettings())
    private var now by mutableLongStateOf(System.currentTimeMillis())
    private var asked = false
    private var recordAsked by mutableStateOf(false)
    /** Set while a system screen we opened (picker, permission) is on top, so we don't lock behind it. */
    private var away = false

    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) startRecording() else toast("Voice notes need the microphone. You can allow it in the phone's settings.")
    }

    private val saveZip = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) lifecycleScope.launch {
            message = runCatching { store.export(uri) }.fold({ "Exported." }, { "Export didn't work: ${it.message}" })
        }
    }

    private val askNotify = registerForActivityResult(ActivityResultContracts.RequestPermission()) { readRing() }

    private val listen = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val words = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        val to = hearing
        hearing = null
        if (!words.isNullOrBlank()) {
            if (to != null) to(words) else draft = Draft.from(words, System.currentTimeMillis(), h24())
        }
    }

    private val chooseSound = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) {
            @Suppress("DEPRECATION")
            val uri = result.data?.getParcelableExtra<Uri>(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
            Ringing.prefs(this).edit().putString("sound", uri?.toString()).apply()
            readRing()
        }
    }

    private fun h24() = android.text.format.DateFormat.is24HourFormat(this)

    private fun readRing() {
        val notes = getSystemService(NotificationManager::class.java)
        val sleep = Ringing.sleep(this)
        val sound = Ringing.sound(this)
        ring = RingSettings(
            Ringing.enabled(this), sleep.from, sleep.to,
            sound?.let { runCatching { RingtoneManager.getRingtone(this, it)?.getTitle(this) }.getOrNull() } ?: "Phone default",
            notes.areNotificationsEnabled(), Build.VERSION.SDK_INT < 34 || notes.canUseFullScreenIntent(),
            getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName),
        )
    }

    private fun rearm() {
        lifecycleScope.launch { Alarms.rearm(this@MainActivity) }
    }

    private fun askForNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && !asked &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            asked = true
            away = true
            askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        themeName = prefs.getString("theme", "dark")!!
        holeOn = prefs.getBoolean("hole_moves", true)
        lockOn = prefs.getBoolean("lock", false)
        locked = lockOn
        savedInstanceState?.getStringArrayList("routes")?.let { routes = it }
        lifecycleScope.launch {
            store.seed()
            refreshWidget(this@MainActivity)
        }
        seen = prefs.getStringSet("hints", emptySet()).orEmpty().toSet()
        Sync.load(this)
        SyncWorker.schedule(this)
        updates.check(quiet = true)
        if (savedInstanceState == null) handle(intent)

        setContent {
            val config = LocalConfiguration.current
            val dark = when (themeName) {
                "light" -> false
                "system" -> config.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
                else -> true
            }
            val route = routes.last()
            // A trip's dusk picture runs under the status bar, so its icons stay light.
            LaunchedEffect(dark, route) {
                val scene = route.startsWith("picture:") || (route.startsWith("page:") && config.screenWidthDp < 700 &&
                    store.dao.get(route.substringAfter(':'))?.json()?.has("hero") == true)
                val bar = if (dark || scene) SystemBarStyle.dark(0) else SystemBarStyle.light(0, 0)
                enableEdgeToEdge(bar, if (dark) SystemBarStyle.dark(0) else SystemBarStyle.light(0, 0))
            }
            val items by remember { store.dao.live() }.collectAsStateWithLifecycle(emptyList())
            val sync by Sync.state.collectAsStateWithLifecycle()
            val update by updates.state.collectAsStateWithLifecycle()
            val focus = remember { FocusRequester() }
            LaunchedEffect(focusTick, locked) {
                if (focusTick > 0 && !locked) {
                    delay(250)
                    runCatching { focus.requestFocus() }
                    focusTick = 0
                }
            }
            // The widget's mic waits for the unlock.
            LaunchedEffect(recordAsked, locked) {
                if (recordAsked && !locked) {
                    recordAsked = false
                    if (recording == null) mic("")
                }
            }
            // While waiting for approval, ask again on open and every 15 seconds.
            val pairing = showPairing(sync)
            val owner = LocalLifecycleOwner.current
            LaunchedEffect(pairing) {
                if (pairing) owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    while (true) {
                        runCatching { Sync.run(applicationContext) }
                        delay(15_000)
                    }
                }
            }
            LaunchedEffect(Unit) {
                while (true) {
                    now = System.currentTimeMillis()
                    today = LocalDate.now()
                    delay(20_000)
                }
            }
            GargantuaTheme(dark) {
                CompositionLocalProvider(LocalActions provides this, LocalFiles provides store.dir, LocalBack provides true) {
                    if (locked) LockScreen() else {
                        BackHandler(enabled = routes.size > 1) { back() }
                        Root(
                            UiState(
                                items, today, themeName, holeOn, lockOn, sync, update, updates.currentVersion, recording, message,
                                now = now, h24 = h24(), draft = draft, ring = ring, filed = filed, moving = moving, crash = crash,
                                hint = hintFor(route)?.takeIf { it.first !in seen }?.second.orEmpty(),
                            ),
                            route, focus,
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun LockScreen() {
        val p = LocalPalette.current
        Box(Modifier.fillMaxSize().background(p.bg).clickable { unlock() }, contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Gargantua", style = face(Face.Title, 30f, p.tx))
                Text("Tap to unlock", Modifier.padding(top = 8.dp), style = face(Face.Regular, 16f, p.dim))
            }
        }
    }

    private fun unlock() {
        if (prompting) return
        prompting = true
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                prompting = false
                locked = false
            }

            override fun onAuthenticationError(code: Int, text: CharSequence) {
                prompting = false
                // With no screen lock on the phone there is nothing to check against: don't trap the owner out.
                if (code == BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL) locked = false
            }
        }
        val info = BiometricPrompt.PromptInfo.Builder().setTitle("Unlock Gargantua")
        if (Build.VERSION.SDK_INT >= 30) info.setAllowedAuthenticators(BIOMETRIC_WEAK or DEVICE_CREDENTIAL)
        else @Suppress("DEPRECATION") info.setDeviceCredentialAllowed(true)
        BiometricPrompt(this, ContextCompat.getMainExecutor(this), callback).authenticate(info.build())
    }

    override fun onResume() {
        super.onResume()
        away = false
        today = LocalDate.now()
        now = System.currentTimeMillis()
        Sync.load(this)
        SyncWorker.now(this)
        crash = App.last(this)
        readRing()
        rearm()
        if (locked) unlock()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            stopRecording()
            if (lockOn && !away && !prompting) locked = true
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList("routes", ArrayList(routes))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent) {
        if (intent.getBooleanExtra(EXTRA_NEW, false)) {
            routes = listOf("home", "reminders")
            draft = Draft.from("", System.currentTimeMillis(), h24())
        }
        intent.getStringExtra(EXTRA_REMINDER)?.let { id ->
            lifecycleScope.launch {
                val item = store.dao.get(id)
                if (item?.kind == "parcel") routes = listOf("home", "parcels", "parcel:$id") else {
                    routes = listOf("home", "reminders")
                    draft = item?.takeIf { !it.deleted }?.let { Draft.of(it) }
                }
            }
        }
        if (intent.getBooleanExtra(EXTRA_FOCUS, false)) {
            routes = listOf("home")
            focusTick++
        }
        // Only the widget can reach this private entry, so no other app can start the microphone.
        if (intent.component?.className?.endsWith(".RecordEntry") == true) {
            routes = listOf("home")
            recordAsked = true
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    // Actions

    override fun open(route: String) {
        if (route == routes.last()) return
        if (route == "reminders") askForNotifications()
        message = ""
        // On the tablet the side list swaps the page instead of piling screens up.
        val wide = resources.configuration.screenWidthDp >= 700 && !route.startsWith("picture:") && !route.startsWith("day:") && !route.startsWith("parcel:") && !route.startsWith("title:")
        routes = if (wide) listOf("home", route) else routes + route
    }

    override fun back() {
        if (routes.size > 1) routes = routes.dropLast(1)
    }

    override fun tick(blockId: String, lineId: String) { lifecycleScope.launch { store.tick(blockId, lineId) } }
    override fun notToday(id: String) { lifecycleScope.launch { store.notToday(id) } }
    override fun delete(id: String) { lifecycleScope.launch { store.delete(id) } }

    override fun drop(text: String, about: String) {
        lifecycleScope.launch {
            val id = store.dropText(text, about)
            if (id.isEmpty()) return@launch
            // What was said about the day stays where it is.
            val read = if (about.isEmpty()) Filing.read(text) else Filed.Unsure(text)
            if (read is Filed.Remind) {
                open("reminders")
                draft = Draft.from(read.text, System.currentTimeMillis(), h24()).copy(dropId = id)
                return@launch
            }
            val item = store.dao.get(id)
            val went = store.file(read) ?: return@launch toast("Dropped. Saved on this device.")
            store.remove(id)
            filed = "Added to ${went.first}"
            takeBack = went.second
            filedDrop = item
            filedTimer?.cancel()
            filedTimer = launch { delay(8000); filed = "" }
        }
    }

    private fun unfile(then: (Item) -> Unit) {
        val back = takeBack ?: return
        val item = filedDrop ?: return
        takeBack = null
        filed = ""
        lifecycleScope.launch {
            back()
            store.restore(item)
            then(item)
        }
    }

    override fun undoFiled() = unfile {}
    override fun changeFiled() = unfile { moving = it.id }
    override fun moved() { moving = "" }
    override fun edit(change: suspend (Store) -> Unit) { lifecycleScope.launch { change(store) } }
    override fun choose(id: String, matches: List<JSONObject>) { lifecycleScope.launch { Sync.choose(applicationContext, id, matches) } }
    override fun refreshParcels(id: String, done: () -> Unit) { lifecycleScope.launch { Sync.refresh(applicationContext, id); done() } }

    override fun gotIt() {
        val key = hintFor(routes.last())?.first ?: return
        seen = seen + key
        prefs.edit().putStringSet("hints", seen).apply()
    }

    override fun pickFile(page: String, tab: String) {
        pickInto = page to tab
        away = true
        runCatching { pick.launch("*/*") }.onFailure { toast("No file picker on this device.") }
    }

    override fun hear(words: (String) -> Unit) {
        hearing = words
        speak()
    }

    override fun mic(about: String) {
        if (recording != null) return stopRecording()
        recordingAbout = about
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startRecording()
        else {
            away = true
            askMic.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun startRecording() {
        val file = store.file("voice-${System.currentTimeMillis()}.m4a")
        @Suppress("DEPRECATION")
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else MediaRecorder()
        try {
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioEncodingBitRate(64_000)
            r.setAudioSamplingRate(44_100)
            r.setOutputFile(file.path)
            r.prepare()
            r.start()
        } catch (e: Exception) {
            r.release()
            file.delete()
            toast("Couldn't start recording.")
            return
        }
        recorder = r
        recordingFile = file
        recording = 0
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        ticker = lifecycleScope.launch {
            while (true) {
                delay(1000)
                recording = (recording ?: 0) + 1
            }
        }
    }

    private fun stopRecording() {
        val r = recorder ?: return
        recorder = null
        ticker?.cancel()
        recording = null
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val file = recordingFile ?: return
        val ok = runCatching { r.stop() }.isSuccess
        r.release()
        if (!ok) {
            file.delete()
            return
        }
        val about = recordingAbout
        lifecycleScope.launch {
            store.dropVoice(file, about)
            toast("Voice note saved.")
        }
    }

    override fun openFile(name: String) {
        val file = store.file(name)
        if (!Logic.isSafeName(name) || !file.isFile) return toast("That file arrives with the next sync.")
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase())
            ?: if (file.extension == "m4a") "audio/mp4" else "*/*"
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        away = true
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        }.onFailure { toast("No app here can open that.") }
    }

    override fun setTheme(theme: String) {
        themeName = theme
        prefs.edit().putString("theme", theme).apply()
        lifecycleScope.launch { refreshWidget(this@MainActivity) }
    }

    override fun setHoleMoves(on: Boolean) {
        holeOn = on
        prefs.edit().putBoolean("hole_moves", on).apply()
    }

    override fun setLock(on: Boolean) {
        lockOn = on
        prefs.edit().putBoolean("lock", on).apply()
    }

    override fun checkUpdate() = updates.check()

    override fun installUpdate() {
        (updates.state.value as? UpdateState.Available)?.let {
            away = true
            updates.install(it.info)
        }
    }

    override fun export() {
        away = true
        saveZip.launch("gargantua-${LocalDate.now()}.zip")
    }

    override fun website() {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://vesper.nbansal28.com"))) }
    }

    override fun saveReminder(id: String?, title: String, rem: Rem) {
        askForNotifications()
        lifecycleScope.launch { store.saveReminder(id, title, rem) }
    }

    override fun finish(id: String) { lifecycleScope.launch { store.finish(id) } }
    override fun unfinish(id: String) { lifecycleScope.launch { store.unfinish(id) } }
    override fun restore(item: Item) { lifecycleScope.launch { store.restore(item) } }
    override fun arrive(id: String) { lifecycleScope.launch { store.arrive(id) } }
    override fun draftTaken() { draft = null }

    override fun speak() {
        away = true
        runCatching {
            listen.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM))
        }.onFailure { toast("This device has no speech input.") }
    }

    override fun copy(text: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Gargantua", text))
        if (Build.VERSION.SDK_INT < 33) toast("Copied")
    }

    override fun openLink(url: String) {
        // Links come from emails: only web pages.
        if (!url.startsWith("https://") && !url.startsWith("http://")) return toast("That isn't a web link.")
        away = true
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }.onFailure { toast("No app here can open that.") }
    }

    override fun setRingHere(on: Boolean) {
        Ringing.prefs(this).edit().putBoolean("ring_here", on).apply()
        readRing()
        if (on) askForNotifications()
        rearm()
    }

    override fun setSleep(from: Int, to: Int) {
        Ringing.prefs(this).edit().putInt("sleep_from", from).putInt("sleep_to", to).apply()
        readRing()
        rearm()
    }

    override fun pickSound() {
        away = true
        runCatching {
            chooseSound.launch(
                Intent(RingtoneManager.ACTION_RINGTONE_PICKER).putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
                    .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                    .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, Ringing.sound(this)),
            )
        }.onFailure { toast("No sound picker on this device.") }
    }

    override fun allow(what: String) {
        away = true
        val own = Uri.parse("package:$packageName")
        val intent = when {
            what == "full" && Build.VERSION.SDK_INT >= 34 -> Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, own)
            what == "battery" -> Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            else -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        }
        runCatching { startActivity(intent) }.onFailure { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, own)) }
    }

    override fun testRing() {
        askForNotifications()
        Alarms.test(this)
        message = "Ringing in 10 seconds."
    }

    override fun syncNow() {
        Sync.load(this)
        SyncWorker.now(this)
        message = "Sync runs as soon as there is signal."
    }
}
