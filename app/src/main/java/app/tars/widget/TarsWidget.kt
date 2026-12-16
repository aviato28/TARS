package app.tars.widget

import android.content.Context
import android.content.Intent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.*
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.*
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.layout.*
import androidx.glance.unit.ColorProvider
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import app.tars.MainActivity
import app.tars.data.*

private val BG = Color(0xFF0E1214)
private val CARD = Color(0xFF1B2226)
private val TEAL = Color(0xFF2DD4BF)
private val DIM = Color(0xFF8A9BA3)
private val FG = Color(0xFFE6EEF0)

class TarsWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val dao = TarsDb.get(context).dao()
        val since = startOfToday()
        val notes = dao.notesSince(since, 3)
        val water = dao.sumSinceNow("water", since)
        val coffee = dao.sumSinceNow("coffee", since)
        val mood = dao.lastMoodSince(since)
        provideContent { Content(notes, water, coffee, mood) }
    }

    @androidx.compose.runtime.Composable
    private fun Content(notes: List<Note>, water: Int, coffee: Int, mood: Int?) {
        Column(GlanceModifier.fillMaxSize().background(BG).cornerRadius(24.dp).padding(10.dp)) {
            Row(GlanceModifier.fillMaxWidth().height(40.dp).background(CARD).cornerRadius(20.dp)
                .padding(horizontal = 14.dp).clickable(actionStartActivity(Intent(LocalContext.current, MainActivity::class.java))),
                verticalAlignment = Alignment.CenterVertically) {
                Text("+ jot", style = TextStyle(color = ColorProvider(TEAL), fontSize = 15.sp, fontWeight = FontWeight.Bold))
                Spacer(GlanceModifier.defaultWeight())
                Text("TARS", style = TextStyle(color = ColorProvider(DIM), fontSize = 11.sp))
            }
            Spacer(GlanceModifier.height(6.dp))
            Column(GlanceModifier.defaultWeight().fillMaxWidth()) {
                if (notes.isEmpty()) {
                    Text("Nothing jotted today", style = TextStyle(color = ColorProvider(DIM), fontSize = 12.sp))
                } else notes.forEach {
                    Text(it.text.lines().first(), maxLines = 1,
                        style = TextStyle(color = ColorProvider(FG), fontSize = 13.sp),
                        modifier = GlanceModifier.padding(vertical = 1.dp))
                }
            }
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Chip("💧 +250 · ${water} ml", actionRunCallback<WaterAction>(), GlanceModifier.defaultWeight())
                Spacer(GlanceModifier.width(6.dp))
                Chip("☕ +1 · $coffee", actionRunCallback<CoffeeAction>(), GlanceModifier.defaultWeight())
            }
            Spacer(GlanceModifier.height(6.dp))
            Row(GlanceModifier.fillMaxWidth()) {
                MOODS.forEachIndexed { i, face ->
                    val sel = mood == i + 1
                    Box(GlanceModifier.defaultWeight().height(32.dp)
                        .background(if (sel) TEAL.copy(alpha = 0.3f) else CARD).cornerRadius(16.dp)
                        .clickable(actionRunCallback<MoodAction>(actionParametersOf(MoodKey to i + 1))),
                        contentAlignment = Alignment.Center) {
                        Text(face, style = TextStyle(fontSize = 16.sp))
                    }
                    if (i < MOODS.lastIndex) Spacer(GlanceModifier.width(4.dp))
                }
            }
        }
    }

    @androidx.compose.runtime.Composable
    private fun Chip(label: String, action: androidx.glance.action.Action, modifier: GlanceModifier) {
        Box(modifier.height(32.dp).background(CARD).cornerRadius(16.dp).clickable(action),
            contentAlignment = Alignment.Center) {
            Text(label, maxLines = 1, style = TextStyle(color = ColorProvider(FG), fontSize = 12.sp))
        }
    }
}

val MoodKey = ActionParameters.Key<Int>("mood")

class WaterAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) { Repo(context).water() }
}
class CoffeeAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) { Repo(context).coffee() }
}
class MoodAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        parameters[MoodKey]?.let { Repo(context).mood(it) }
    }
}

class TarsWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TarsWidget()
}
