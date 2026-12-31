package com.vesper28.gargantua.widget

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.*
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.layout.*
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextDecoration
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.vesper28.gargantua.EXTRA_NEW
import com.vesper28.gargantua.EXTRA_REMINDER
import com.vesper28.gargantua.MainActivity
import com.vesper28.gargantua.R
import com.vesper28.gargantua.data.Db
import com.vesper28.gargantua.data.Rem
import com.vesper28.gargantua.data.Store
import com.vesper28.gargantua.ui.DarkPalette
import com.vesper28.gargantua.ui.LightPalette
import com.vesper28.gargantua.ui.Palette
import com.vesper28.gargantua.ui.Row_
import com.vesper28.gargantua.ui.sections
import kotlinx.coroutines.delay

/** How long a ticked line stays, so it can be undone. */
private const val LINGER = 5_000L

val ID = ActionParameters.Key<String>("id")

fun openItem(context: Context, id: String): Intent =
    Intent(context, MainActivity::class.java).setData(Uri.parse("gargantua://widget/${Uri.encode(id)}")).putExtra(EXTRA_REMINDER, id)

class FinishAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        Store(context).finish(parameters[ID] ?: return)
        // Then the list closes up.
        delay(LINGER + 500)
        refreshWidget(context)
    }
}

class UndoAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        Store(context).unfinish(parameters[ID] ?: return)
    }
}

class RemindersWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val items = Db.get(context).items().all().filter { !it.deleted }
        val theme = context.getSharedPreferences("app", Context.MODE_PRIVATE).getString("theme", "dark")
        val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val p = if (theme == "light" || (theme == "system" && !night)) LightPalette else DarkPalette
        val now = System.currentTimeMillis()
        val h24 = android.text.format.DateFormat.is24HourFormat(context)
        // A ticked repeat has already moved on: it stays where it was until it goes.
        val undo = context.getSharedPreferences("undo", Context.MODE_PRIVATE)
        val rows = rows(items, now, h24).sortedBy { r ->
            val rem = if (r.done) undo.getString(r.item.id, null)?.let { Rem.of(r.item.copy(body = it)) } ?: r.rem else r.rem
            if (rem.snoozed > 0) rem.snoozed else rem.at
        }
        provideContent { Body(context, p, rows) }
    }

    /** Everything open, soonest first, plus what was ticked a moment ago. */
    private fun rows(items: List<com.vesper28.gargantua.data.Item>, now: Long, h24: Boolean): List<Row_> {
        val coming = sections(items, 1, now, h24)
        val overdue = sections(items, 0, now, h24).filter { it.first == "Overdue" }
        val all = (overdue + coming).flatMap { (name, rows) ->
            rows.map { if (name == "Today" && !it.done) it.copy(label = "Today, ${it.label}") else it }
        }
        val justNow = sections(items, 3, now, h24).flatMap { it.second }.filter { now - it.at in 0..LINGER }.map { it.copy(label = "Done") }
        val ids = justNow.map { it.item.id }.toSet()
        return all.filter { !it.done && it.item.id !in ids } + justNow
    }

    @Composable
    private fun Body(context: Context, p: Palette, rows: List<Row_>) {
        fun style(size: Int, color: Color, weight: FontWeight = FontWeight.Normal, struck: Boolean = false) =
            TextStyle(color = ColorProvider(color), fontSize = size.sp, fontWeight = weight, textDecoration = if (struck) TextDecoration.LineThrough else null)
        val add = Intent(context, MainActivity::class.java).setData(Uri.parse("gargantua://new")).putExtra(EXTRA_NEW, true)
        Column(GlanceModifier.fillMaxSize().background(p.bg.copy(alpha = .94f)).cornerRadius(28.dp).padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(GlanceModifier.fillMaxWidth().padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Reminders", GlanceModifier.defaultWeight().clickable(actionStartActivity(openItem(context, ""))), style = style(20, p.tx, FontWeight.Bold), maxLines = 1)
                Box(GlanceModifier.size(38.dp).background(p.ac).cornerRadius(19.dp).clickable(actionStartActivity(add)), contentAlignment = Alignment.Center) {
                    Image(ImageProvider(R.drawable.ic_plus), "New reminder", GlanceModifier.size(21.dp), colorFilter = ColorFilter.tint(ColorProvider(p.on)))
                }
            }
            if (rows.isEmpty()) Text("Nothing to remember", GlanceModifier.padding(6.dp), style = style(14, p.dim))
            LazyColumn(GlanceModifier.fillMaxWidth().defaultWeight()) {
                items(rows) { row ->
                    val params = actionParametersOf(ID to row.item.id)
                    Row(GlanceModifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            GlanceModifier.size(40.dp).clickable(if (row.done) actionRunCallback<UndoAction>(params) else actionRunCallback<FinishAction>(params)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Image(
                                ImageProvider(if (row.done) R.drawable.ic_ticked else R.drawable.ic_circle), if (row.done) "Undo" else "Done",
                                GlanceModifier.size(24.dp), colorFilter = ColorFilter.tint(ColorProvider(if (row.done) p.ac else p.dim)),
                            )
                        }
                        Column(GlanceModifier.defaultWeight().padding(start = 6.dp, end = 8.dp).clickable(actionStartActivity(openItem(context, row.item.id)))) {
                            Text(row.item.title, style = style(16, if (row.done) p.dim else p.tx, FontWeight.Medium, row.done), maxLines = 1)
                            Text(row.label, style = style(13, p.dim), maxLines = 1)
                        }
                        val icon = if (row.rem.keeps) R.drawable.ic_alarm else if (row.rem.repeat != null) R.drawable.ic_repeat else null
                        if (icon != null) Image(ImageProvider(icon), null, GlanceModifier.size(18.dp), colorFilter = ColorFilter.tint(ColorProvider(p.cop)))
                    }
                }
            }
        }
    }
}

class RemindersReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = RemindersWidget()
}
