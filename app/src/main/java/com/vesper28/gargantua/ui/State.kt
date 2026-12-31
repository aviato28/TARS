package com.vesper28.gargantua.ui

import android.graphics.BitmapFactory
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.vesper28.gargantua.data.Item
import com.vesper28.gargantua.data.Rem
import com.vesper28.gargantua.data.Sleep
import com.vesper28.gargantua.sync.SyncState
import com.vesper28.gargantua.update.UpdateState
import java.io.File
import java.time.LocalDate

/** Everything the screens show. Plain data, so they render without a device. */
data class UiState(
    val items: List<Item> = emptyList(),
    val today: LocalDate = LocalDate.now(),
    val theme: String = "dark",
    val holeMoves: Boolean = true,
    val lock: Boolean = false,
    val sync: SyncState = SyncState(),
    val update: UpdateState = UpdateState.Idle,
    val version: String = "",
    /** Seconds recorded so far, or null when not recording. */
    val recording: Int? = null,
    val message: String = "",
    val now: Long = System.currentTimeMillis(),
    val h24: Boolean = false,
    /** A reminder waiting to open in the sheet, and the tab to start on. */
    val draft: Draft? = null,
    val reminderTab: Int = 0,
    val ring: RingSettings = RingSettings(),
    /** A line that was just filed: what to say. */
    val filed: String = "",
    val moving: String = "",
    val hint: String = "",
    /** The last crash on this device, or empty. */
    val crash: String = "",
) {
    val sleep get() = Sleep(ring.sleepFrom, ring.sleepTo)
    fun kind(k: String) = items.filter { it.kind == k && !it.deleted }
    fun item(id: String) = items.firstOrNull { it.id == id && !it.deleted }
    fun children(id: String) = items.filter { it.parent == id && it.kind == "block" && !it.deleted }.sortedBy { it.ord }
    val pages get() = kind("page").sortedBy { it.ord }
}

/** The "Reminders" part of Settings. */
data class RingSettings(
    val here: Boolean = true, val sleepFrom: Int = 0, val sleepTo: Int = 420, val sound: String = "Phone default",
    val notify: Boolean = true, val fullScreen: Boolean = true, val battery: Boolean = true,
)

/** Off where screens are drawn without an activity. */
val LocalBack = staticCompositionLocalOf { false }

/** What the screens can ask for. */
interface Actions {
    fun open(route: String) {}
    fun back() {}
    fun tick(blockId: String, lineId: String) {}
    fun notToday(id: String) {}
    fun drop(text: String, about: String) {}
    fun mic(about: String) {}
    fun delete(id: String) {}
    fun openFile(name: String) {}
    fun setTheme(theme: String) {}
    fun setHoleMoves(on: Boolean) {}
    fun setLock(on: Boolean) {}
    fun checkUpdate() {}
    fun installUpdate() {}
    fun export() {}
    fun website() {}
    fun syncNow() {}
    fun saveReminder(id: String?, title: String, rem: Rem) {}
    fun finish(id: String) {}
    fun unfinish(id: String) {}
    fun restore(item: Item) {}
    fun draftTaken() {}
    fun speak() {}
    fun arrive(id: String) {}
    fun copy(text: String) {}
    fun openLink(url: String) {}
    fun setRingHere(on: Boolean) {}
    fun setSleep(from: Int, to: Int) {}
    fun pickSound() {}
    fun allow(what: String) {}
    fun testRing() {}
    fun edit(change: suspend (com.vesper28.gargantua.data.Store) -> Unit) {}
    fun pickFile(page: String, tab: String) {}
    fun hear(words: (String) -> Unit) {}
    fun choose(id: String, matches: List<org.json.JSONObject>) {}
    fun refreshParcels(id: String, done: () -> Unit) {}
    fun undoFiled() {}
    fun changeFiled() {}
    fun moved() {}
    fun gotIt() {}
}

val LocalActions = staticCompositionLocalOf<Actions> { object : Actions {} }
val LocalFiles = staticCompositionLocalOf<File?> { null }

/** Decodes a stored picture no larger than needed. */
fun loadPicture(dir: File?, name: String, maxSide: Int): ImageBitmap? {
    val f = File(dir ?: return null, name)
    if (!f.isFile) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(f.path, bounds)
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxSide) sample *= 2
    return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
}
