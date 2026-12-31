package com.vesper28.gargantua

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import com.vesper28.gargantua.data.Store
import kotlinx.coroutines.launch

/** "Share to Gargantua": saves at once and gets out of the way. */
class ShareActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return finish()
        val uris: List<Uri> = if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
            IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        } else listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty()
        lifecycleScope.launch {
            val saved = runCatching { Store(this@ShareActivity).dropShared(uris, text) }.getOrDefault(0)
            val note = when {
                saved == 0 -> "Couldn't save that."
                saved < uris.size -> "Dropped $saved of ${uris.size}. The rest couldn't be read."
                else -> "Dropped into Gargantua."
            }
            Toast.makeText(applicationContext, note, Toast.LENGTH_SHORT).show()
            finish()
        }
    }
}
