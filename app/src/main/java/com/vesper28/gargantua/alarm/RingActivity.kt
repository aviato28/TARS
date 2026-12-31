package com.vesper28.gargantua.alarm

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import com.vesper28.gargantua.data.Db
import com.vesper28.gargantua.data.Rem
import com.vesper28.gargantua.ui.GargantuaTheme
import com.vesper28.gargantua.ui.RingScreen
import androidx.lifecycle.lifecycleScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch

/** Over the lock screen while a "Keep ringing" reminder sounds. */
class RingActivity : ComponentActivity() {
    private var title by mutableStateOf("")
    private var note by mutableStateOf("")
    private var pills by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true) }
        else @Suppress("DEPRECATION") window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val theme = getSharedPreferences("app", MODE_PRIVATE).getString("theme", "dark")
        val night = resources.configuration.uiMode and 0x30 == 0x20
        val dark = theme == "dark" || (theme == "system" && night)
        enableEdgeToEdge(if (dark) SystemBarStyle.dark(0) else SystemBarStyle.light(0, 0))
        showing = this
        load(intent)
        setContent {
            GargantuaTheme(dark) {
                RingScreen(title, note, pills = pills) { until ->
                    val id = intent.getStringExtra(EXTRA_ID).orEmpty()
                    sendBroadcast(
                        Intent(this, AlarmReceiver::class.java).setAction(if (until == 0L) ACTION_DONE else ACTION_SNOOZE)
                            .putExtra(EXTRA_ID, id).putExtra(EXTRA_UNTIL, until),
                    )
                    finish()
                }
            }
        }
    }

    override fun onDestroy() {
        if (showing === this) showing = null
        super.onDestroy()
    }

    companion object {
        @Volatile private var showing: RingActivity? = null

        fun close(id: String) {
            showing?.takeIf { it.intent.getStringExtra(EXTRA_ID) == id }?.let { it.runOnUiThread { it.finish() } }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        load(intent)
    }

    private fun load(intent: Intent) {
        val id = intent.getStringExtra(EXTRA_ID).orEmpty()
        title = if (id == TEST_ID) "Test reminder" else ""
        lifecycleScope.launch {
            Db.get(this@RingActivity).items().get(id)?.let {
                title = it.title
                note = Rem.of(it)?.note.orEmpty()
                pills = Rem.of(it)?.pills == true
            }
        }
    }
}
