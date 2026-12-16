package app.tars.data

import android.content.Context
import app.tars.widget.TarsWidget
import androidx.glance.appwidget.updateAll

/** Single write path so the widget refreshes after every change. */
class Repo(context: Context) {
    private val ctx = context.applicationContext
    val dao = TarsDb.get(ctx).dao()

    suspend fun jot(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        dao.insert(Note(text = t)); refresh()
    }

    suspend fun deleteNote(id: Long) { dao.deleteNote(id); refresh() }

    suspend fun water() { dao.insert(HealthLog(type = "water", value = 250)); refresh() }
    suspend fun coffee() { dao.insert(HealthLog(type = "coffee", value = 1)); refresh() }
    suspend fun mood(v: Int) { dao.insert(HealthLog(type = "mood", value = v)); refresh() }

    private suspend fun refresh() { TarsWidget().updateAll(ctx) }
}

val MOODS = listOf("😞", "😕", "😐", "🙂", "😄")
