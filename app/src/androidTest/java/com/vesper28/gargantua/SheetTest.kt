package com.vesper28.gargantua

import android.Manifest
import android.content.Intent
import android.os.Build
import androidx.test.rule.GrantPermissionRule
import com.vesper28.gargantua.data.Filing
import com.vesper28.gargantua.data.Reader
import com.vesper28.gargantua.data.parcelAlerts
import java.time.ZoneId
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vesper28.gargantua.data.Db
import com.vesper28.gargantua.data.Item
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Every way into the reminder sheet, on a real Android. */
@RunWith(AndroidJUnit4::class)
class SheetTest {
    @get:Rule val rule = createEmptyComposeRule()
    // The system's permission dialog would cover the app.
    @get:Rule val notify: GrantPermissionRule =
        if (Build.VERSION.SDK_INT >= 33) GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS) else GrantPermissionRule.grant()

    private fun open(data: Boolean = true, intent: Intent.() -> Unit, act: () -> Unit = {}) {
        val c = ApplicationProvider.getApplicationContext<android.content.Context>()
        val now = System.currentTimeMillis()
        runBlocking {
            val rows = listOf(Item("r", "reminder", title = "Sample", body = """{"at":1798774200000,"zone":"Asia/Kolkata","repeat":{"every":"day","days":[]},"pills":true}""")) +
                (0..13).map { Item("d$it", "duty", body = """{"start":${now + it * 86400000L},"end":${now + it * 86400000L + 3600000},"type":"flight"}""") }
            Db.get(c).items().putAll(rows.map { it.copy(deleted = !data) })
        }
        ActivityScenario.launch<MainActivity>(Intent(c, MainActivity::class.java).apply(intent)).use {
            rule.waitForIdle()
            act()
            rule.waitUntil(10_000) { rule.onAllNodesWithText("This is for my pills").fetchSemanticsNodes().isNotEmpty() }
        }
    }

    private fun typed() { rule.onNode(hasSetTextAction()).performImeAction() }

    @Test fun widgetPlus() = open(intent = { putExtra(EXTRA_NEW, true) })
    @Test fun widgetPlusNoData() = open(data = false, intent = { putExtra(EXTRA_NEW, true) })
    @Test fun widgetTitleThenTap() = open(intent = { putExtra(EXTRA_REMINDER, "") }) {
        rule.onNodeWithText("Coming").performClick()
        rule.onNodeWithText("Sample").performClick()
    }
    @Test fun widgetRow() = open(intent = { putExtra(EXTRA_REMINDER, "r") })
    @Test fun screenPlus() = open(intent = { putExtra(EXTRA_REMINDER, "") }, act = ::typed)
    @Test fun screenPlusNoData() = open(data = false, intent = { putExtra(EXTRA_REMINDER, "") }, act = ::typed)
    /** Every line reader, with Android's own regex engine. The spoken lines go through these too. */
    @Test fun readersRunOnAndroid() {
        listOf("", "call at 5:30", "call at 5.30 pm", "in an hour", "every monday at 9am", "tomorrow tonight", "watch: a film", "add it to my watchlist", "gift a mug for Sam", "Sam would like a kite")
            .forEach {
                Reader.read(it, System.currentTimeMillis(), ZoneId.of("Asia/Kolkata"))
                Filing.read(it)
            }
        parcelAlerts(listOf(Item("p", "parcel", body = """{"stage":2,"status":"delayed"}""")), emptySet())
    }
    @Test fun remindMeOnHome() = open(intent = {}) {
        rule.onNode(hasSetTextAction()).performTextInput("remind me to stretch at 9pm")
        rule.onNode(hasSetTextAction()).performImeAction()
    }
}
