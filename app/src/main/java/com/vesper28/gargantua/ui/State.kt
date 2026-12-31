package com.vesper28.gargantua.ui

import android.graphics.BitmapFactory
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.vesper28.gargantua.data.Item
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
) {
    fun kind(k: String) = items.filter { it.kind == k && !it.deleted }
    fun item(id: String) = items.firstOrNull { it.id == id && !it.deleted }
    fun children(id: String) = items.filter { it.parent == id && it.kind == "block" && !it.deleted }.sortedBy { it.ord }
    val pages get() = kind("page").sortedBy { it.ord }
}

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
