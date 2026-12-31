package com.vesper28.gargantua.widget

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.*
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.layout.*
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.vesper28.gargantua.EXTRA_FOCUS
import com.vesper28.gargantua.MainActivity
import com.vesper28.gargantua.R
import com.vesper28.gargantua.data.Db
import com.vesper28.gargantua.data.Logic
import com.vesper28.gargantua.data.Item
import com.vesper28.gargantua.data.Rem
import com.vesper28.gargantua.data.Times
import androidx.glance.LocalSize
import androidx.glance.action.actionParametersOf
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionRunCallback
import java.time.ZoneId
import com.vesper28.gargantua.ui.DarkPalette
import com.vesper28.gargantua.ui.LightPalette
import com.vesper28.gargantua.ui.Palette
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

suspend fun refreshWidget(context: Context) {
    runCatching { GargantuaWidget().updateAll(context) }
    runCatching { RemindersWidget().updateAll(context) }
}

class GargantuaWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val items = Db.get(context).items().all().filter { !it.deleted }
        val today = LocalDate.now()
        val theme = context.getSharedPreferences("app", Context.MODE_PRIVATE).getString("theme", "dark")
        val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val p = if (theme == "light" || (theme == "system" && !night)) LightPalette else DarkPalette
        val next = Logic.coming(items, today).firstOrNull()
        val headline = Logic.headline(items, today)
        val now = System.currentTimeMillis()
        val h24 = android.text.format.DateFormat.is24HourFormat(context)
        val zone = ZoneId.systemDefault()
        // The next reminder still to come, else the latest one overdue.
        val open = items.mapNotNull { i -> Rem.of(i)?.takeIf { it.doneAt == 0L }?.let { i to (if (it.snoozed > 0) it.snoozed else Times.atMillis(it, zone)) } }
        val reminder = open.filter { it.second >= now }.minByOrNull { it.second } ?: open.maxByOrNull { it.second }
        provideContent {
            Body(
                reminder?.first, reminder?.let { Times.clock(Times.local(it.second, zone).toLocalTime(), h24) }.orEmpty(),
                next?.let { "${it.name} on ${it.date.format(DateTimeFormatter.ofPattern("EEEE", Locale.ENGLISH))}" }.orEmpty(),
                context, p, headline, next?.name ?: "Nothing coming up",
                next?.date?.format(DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.ENGLISH)) ?: "",
            )
        }
    }

    @Composable
    private fun Body(
        reminder: Item?, time: String, later: String,
        context: Context, p: Palette, headline: String, next: String, whenText: String,
    ) {
        // The hole fills the right of the picture: text keeps to the left of it.
        val width = LocalSize.current.width
        val text = GlanceModifier.width((width * 0.58f - 20.dp).coerceAtLeast(96.dp))
        val open = Intent(context, MainActivity::class.java)
        // Distinct data keeps the three tap targets from sharing one pending intent.
        val type = Intent(open).putExtra(EXTRA_FOCUS, true).setData(android.net.Uri.parse("gargantua://type"))
        val voice = Intent().setClassName(context, "com.vesper28.gargantua.RecordEntry")
        fun style(size: Int, color: Color, weight: FontWeight = FontWeight.Normal) =
            TextStyle(color = ColorProvider(color), fontSize = size.sp, fontWeight = weight)

        Column(GlanceModifier.fillMaxSize()) {
            Box(
                GlanceModifier.fillMaxWidth().defaultWeight().background(p.bg.copy(alpha = .94f)).cornerRadius(28.dp)
                    .clickable(actionStartActivity(open)),
            ) {
                Image(
                    ImageProvider(if (p.dark) R.drawable.widget_hole_dark else R.drawable.widget_hole_light), null,
                    GlanceModifier.fillMaxSize(), contentScale = ContentScale.Crop,
                )
                Column(GlanceModifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 18.dp)) {
                    Text(headline, GlanceModifier.width((width * 0.68f - 20.dp).coerceAtLeast(96.dp)), style = style(19, p.tx, FontWeight.Bold), maxLines = 1)
                    Spacer(GlanceModifier.defaultWeight())
                    if (reminder != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                GlanceModifier.size(34.dp).clickable(actionRunCallback<FinishAction>(actionParametersOf(ID to reminder.id))),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                Image(ImageProvider(R.drawable.ic_circle), "Done", GlanceModifier.size(24.dp), colorFilter = ColorFilter.tint(ColorProvider(p.dim)))
                            }
                            Column((if (width > 250.dp) text else GlanceModifier.width(96.dp)).clickable(actionStartActivity(openItem(context, reminder.id)))) {
                                Text(reminder.title, style = style(15, p.tx, FontWeight.Medium), maxLines = 1)
                                Text(time, style = style(14, p.dim), maxLines = 1)
                            }
                        }
                        if (later.isNotEmpty()) Text(later, text.padding(top = 8.dp), style = style(14, p.dim), maxLines = 1)
                    } else {
                        Text(next, text, style = style(16, p.tx, FontWeight.Medium), maxLines = 1)
                        if (whenText.isNotEmpty()) Text(whenText, text, style = style(14, p.dim), maxLines = 1)
                    }
                }
            }
            Spacer(GlanceModifier.height(16.dp))
            Row(
                GlanceModifier.fillMaxWidth().height(56.dp).background(if (p.dark) p.bg.copy(alpha = .94f) else p.pan).cornerRadius(28.dp)
                    .padding(start = 26.dp, end = 8.dp).clickable(actionStartActivity(type)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Drop anything in", GlanceModifier.defaultWeight(), style = style(17, p.dim), maxLines = 1)
                Box(
                    GlanceModifier.size(44.dp).background(p.ac).cornerRadius(22.dp).clickable(actionStartActivity(voice)),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        ImageProvider(R.drawable.ic_mic), "Record a voice note", GlanceModifier.size(21.dp),
                        colorFilter = ColorFilter.tint(ColorProvider(p.on)),
                    )
                }
            }
        }
    }
}

class WidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = GargantuaWidget()
}
