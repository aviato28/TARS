package com.vesper28.gargantua.alarm

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import com.vesper28.gargantua.EXTRA_REMINDER
import com.vesper28.gargantua.MainActivity
import com.vesper28.gargantua.R
import com.vesper28.gargantua.data.Db
import com.vesper28.gargantua.data.Duty
import com.vesper28.gargantua.data.Item
import com.vesper28.gargantua.data.MINUTE
import com.vesper28.gargantua.data.Rem
import com.vesper28.gargantua.data.Sleep
import com.vesper28.gargantua.data.Store
import com.vesper28.gargantua.data.Times
import com.vesper28.gargantua.data.parcelAlerts
import com.vesper28.gargantua.data.str
import com.vesper28.gargantua.widget.refreshWidget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate
import java.time.ZoneId

const val ACTION_RING = "com.vesper28.gargantua.RING"
const val ACTION_DONE = "com.vesper28.gargantua.DONE"
const val ACTION_SNOOZE = "com.vesper28.gargantua.SNOOZE"
const val EXTRA_ID = "id"
const val EXTRA_UNTIL = "until"
const val TEST_ID = "test"

/** What this device does about reminders. */
object Ringing {
    fun prefs(c: Context) = c.getSharedPreferences("alarms", Context.MODE_PRIVATE)

    /** On for phones, off for tablets, so both don't ring. */
    fun enabled(c: Context) = prefs(c).getBoolean("ring_here", c.resources.configuration.smallestScreenWidthDp < 600)
    fun sleep(c: Context) = Sleep(prefs(c).getInt("sleep_from", 0), prefs(c).getInt("sleep_to", 7 * 60))
    fun sound(c: Context): Uri? = prefs(c).getString("sound", null)?.let { Uri.parse(it) }
    /** What a normal reminder plays unless a sound was chosen in Settings. */
    fun chime(c: Context): Uri = sound(c) ?: Uri.parse("android.resource://${c.packageName}/${R.raw.two_notes}")
}

object Alarms {
    private val lock = Mutex()

    private fun manager(c: Context) = c.getSystemService(AlarmManager::class.java)
    private fun notes(c: Context) = c.getSystemService(NotificationManager::class.java)

    private fun broadcast(c: Context, action: String, id: String, until: Long = 0): PendingIntent = PendingIntent.getBroadcast(
        c, 0,
        Intent(c, AlarmReceiver::class.java).setAction(action).setData(Uri.parse("gargantua://alarm/${Uri.encode(id)}/$action/$until"))
            .putExtra(EXTRA_ID, id).putExtra(EXTRA_UNTIL, until),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun openApp(c: Context, id: String): PendingIntent = PendingIntent.getActivity(
        c, 0,
        Intent(c, MainActivity::class.java).setData(Uri.parse("gargantua://open/${Uri.encode(id)}")).putExtra(EXTRA_REMINDER, id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun exact(c: Context, at: Long, what: PendingIntent) {
        val m = manager(c)
        if (Build.VERSION.SDK_INT >= 31 && !m.canScheduleExactAlarms()) m.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, what)
        else m.setAlarmClock(AlarmManager.AlarmClockInfo(at, openApp(c, "")), what)
    }

    fun test(c: Context) = exact(c, System.currentTimeMillis() + 10_000, broadcast(c, ACTION_RING, TEST_ID))

    /**
     * Brings the phone's alarms in line with what is stored. Sounds only when [ring] is set (an alarm woke us);
     * otherwise something already due is armed for a second from now, so it arrives by the same road.
     */
    suspend fun rearm(context: Context, ring: Boolean = false) = lock.withLock {
        val c = context.applicationContext
        val prefs = Ringing.prefs(c)
        val items = Db.get(c).items().all().filter { !it.deleted }
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        val here = Ringing.enabled(c)
        val duties = Duty.of(items)
        val armed = mutableSetOf<String>()
        val edit = prefs.edit()
        val live = mutableSetOf<String>()
        items.forEach { item ->
            val rem = Rem.of(item) ?: return@forEach
            if (rem.doneAt > 0) return@forEach
            val rung = prefs.getLong("rung:${item.id}", 0)
            val plan = Times.plan(rem, rung, now, duties, Ringing.sleep(c), zone)
            // Only a notification for what is still the current ring stays up.
            if (Times.target(rem, now, zone) == rung || rung == 0L) live += item.id
            val due = plan.ringNow
            var wake = plan.arm?.second
            if (due != null && here) {
                if (ring) {
                    show(c, item, rem, due)
                    edit.putLong("rung:${item.id}", due)
                    live += item.id
                } else wake = now + 1000
            }
            if (wake != null && here) {
                exact(c, wake, broadcast(c, ACTION_RING, item.id))
                armed += item.id
            }
        }
        val before = prefs.getStringSet("armed", emptySet()).orEmpty()
        (before - armed).forEach { manager(c).cancel(broadcast(c, ACTION_RING, it)) }
        val shown = prefs.getStringSet("shown", emptySet()).orEmpty()
        shown.filter { it != TEST_ID && (!here || it !in live) }.forEach { dismiss(c, it) }
        // One ringing now stops if it was finished or moved elsewhere.
        RingService.current.let { if (it.isNotEmpty() && it != TEST_ID && (!here || it !in live)) dismiss(c, it) }
        edit.putStringSet("armed", armed).apply()
        // The widgets roll over at midnight.
        val midnight = LocalDate.now().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() + 1000
        manager(c).set(AlarmManager.RTC, midnight, broadcast(c, ACTION_RING, ""))
    }

    fun dismiss(c: Context, id: String) {
        notes(c).cancel(id, 1)
        // A full screen left open must not finish a repeat a second time.
        RingActivity.close(id)
        if (RingService.current == id) c.stopService(Intent(c, RingService::class.java))
        val p = Ringing.prefs(c)
        p.edit().putStringSet("shown", p.getStringSet("shown", emptySet()).orEmpty() - id).apply()
    }

    private fun channel(c: Context, kind: String): String {
        val sound = Ringing.chime(c)
        // A new channel id for each sound: Android never changes an old one's.
        val id = if (kind == "reminder") "chime:${sound.toString().hashCode()}" else kind
        val name = when (kind) { "reminder" -> "Reminders"; "keep" -> "Keep ringing"; else -> "Parcels" }
        val importance = if (kind == "parcel") NotificationManager.IMPORTANCE_LOW else NotificationManager.IMPORTANCE_HIGH
        val channel = NotificationChannel(id, name, importance)
        if (kind == "keep") channel.setSound(null, null) // the service plays it
        if (kind == "reminder") {
            channel.enableVibration(true)
            channel.setSound(sound, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).build())
            notes(c).notificationChannels.filter { (it.id.startsWith("reminder:") || it.id.startsWith("chime:")) && it.id != id }.forEach { notes(c).deleteNotificationChannel(it.id) }
        }
        notes(c).createNotificationChannel(channel)
        return id
    }

    /** Done, 10 min, 1 hour, then Tonight or Tomorrow. */
    private fun actions(c: Context, id: String, pills: Boolean): List<Notification.Action> {
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now()
        val tonight = Times.millis(today.atTime(20, 0), zone)
        val later = if (tonight > now + 60 * MINUTE) "Tonight" to tonight else "Tomorrow" to Times.millis(today.plusDays(1).atTime(11, 0), zone)
        fun action(label: String, intent: PendingIntent) = Notification.Action.Builder(null, label, intent).build()
        if (pills) return listOf(action("Took all", broadcast(c, ACTION_DONE, id))) +
            listOf("After I eat" to now + 45 * MINUTE, later).map { (label, until) -> action(label, broadcast(c, ACTION_SNOOZE, id, until)) }
        return listOf(action("Done", broadcast(c, ACTION_DONE, id))) +
            listOf("10 min" to now + 10 * MINUTE, "1 hour" to now + 60 * MINUTE, later)
                .map { (label, until) -> action(label, broadcast(c, ACTION_SNOOZE, id, until)) }
    }

    fun notification(c: Context, id: String, title: String, text: String, keeps: Boolean, pills: Boolean = false): Notification {
        val b = Notification.Builder(c, channel(c, if (keeps) "keep" else "reminder"))
            .setSmallIcon(R.drawable.ic_bell).setContentTitle(title).setContentText(text)
            .setCategory(if (keeps) Notification.CATEGORY_ALARM else Notification.CATEGORY_REMINDER)
            .setVisibility(Notification.VISIBILITY_PUBLIC).setContentIntent(openApp(c, id))
        actions(c, id, pills).forEach { b.addAction(it) }
        if (keeps) {
            val full = PendingIntent.getActivity(
                c, 0, Intent(c, RingActivity::class.java).setData(Uri.parse("gargantua://ring/${Uri.encode(id)}"))
                    .putExtra(EXTRA_ID, id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            b.setFullScreenIntent(full, true).setContentIntent(full)
        }
        return b.build()
    }

    fun post(c: Context, id: String, n: Notification) {
        runCatching { notes(c).notify(id, 1, n) }
        val p = Ringing.prefs(c)
        p.edit().putStringSet("shown", p.getStringSet("shown", emptySet()).orEmpty() + id).apply()
    }

    private fun show(c: Context, item: Item, rem: Rem, due: Long) {
        val h24 = android.text.format.DateFormat.is24HourFormat(c)
        val said = rem.note.ifEmpty { "You said " + Times.clock(Times.local(due, ZoneId.systemDefault()).toLocalTime(), h24) }
        if (rem.keeps) ringLoud(c, item.id, item.title, said, rem.pills) else post(c, item.id, notification(c, item.id, item.title, said, false, rem.pills))
    }

    fun ringLoud(c: Context, id: String, title: String, text: String, pills: Boolean = false) {
        val start = Intent(c, RingService::class.java).putExtra(EXTRA_ID, id).putExtra("title", title).putExtra("text", text).putExtra("pills", pills)
        runCatching { c.startForegroundService(start) }.onFailure { post(c, id, notification(c, id, title, text, true, pills)) }
    }

    /** One quiet alert each for out for delivery, delivered, and held up. */
    suspend fun parcels(c: Context) {
        val p = Ringing.prefs(c)
        val told = p.getStringSet("out", emptySet()).orEmpty()
        val fresh = parcelAlerts(Db.get(c).items().all(), told)
        fresh.forEach { (key, title, item) ->
            val n = Notification.Builder(c, channel(c, "parcel")).setSmallIcon(R.drawable.ic_bell).setContentTitle(title)
                .setContentText("Your ${item.title} parcel").setAutoCancel(true)
                .setContentIntent(openApp(c, item.id)).build()
            runCatching { notes(c).notify(key, 2, n) }
        }
        if (fresh.isNotEmpty()) p.edit().putStringSet("out", told + fresh.map { it.first }).apply()
    }
}

/** Alarms, notification buttons, and the moments the phone forgets its alarms. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val id = intent.getStringExtra(EXTRA_ID).orEmpty()
                val store = Store(context)
                when (intent.action) {
                    ACTION_DONE -> { Alarms.dismiss(context, id); if (id != TEST_ID) store.finish(id) }
                    ACTION_SNOOZE -> { Alarms.dismiss(context, id); if (id != TEST_ID) store.snooze(id, intent.getLongExtra(EXTRA_UNTIL, 0)) }
                    else -> {
                        if (id == TEST_ID) Alarms.ringLoud(context, TEST_ID, "Test reminder", "This is how Keep ringing sounds")
                        Alarms.rearm(context, ring = intent.action == ACTION_RING)
                        refreshWidget(context)
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }
}

/** Sound and vibration for "Keep ringing", until Done or a snooze, at most ten minutes. */
class RingService : Service() {
    private var player: MediaPlayer? = null
    private val handler = Handler(Looper.getMainLooper())
    private var title = ""
    private var text = ""
    private var pills = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getStringExtra(EXTRA_ID) ?: return START_NOT_STICKY.also { stopSelf() }
        // An earlier one that was still ringing stays as a plain alert.
        if (current.isNotEmpty() && current != id) quiet()
        current = id
        title = intent.getStringExtra("title").orEmpty()
        text = intent.getStringExtra("text").orEmpty()
        pills = intent.getBooleanExtra("pills", false)
        val n = Alarms.notification(this, id, title, text, true, pills)
        val started = runCatching {
            if (Build.VERSION.SDK_INT >= 34) startForeground(FOREGROUND, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)
            else startForeground(FOREGROUND, n)
        }
        // Refused by the phone: the alert still shows.
        if (started.isFailure) {
            quiet()
            stopSelf()
            return START_NOT_STICKY
        }
        silence()
        val audio = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()
        player = runCatching {
            MediaPlayer().apply {
                setAudioAttributes(audio)
                setDataSource(this@RingService, Ringing.sound(this@RingService) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM))
                isLooping = true
                prepare()
                start()
            }
        }.getOrNull()
        @Suppress("DEPRECATION")
        getSystemService(Vibrator::class.java).vibrate(VibrationEffect.createWaveform(longArrayOf(0, 600, 600), 0), audio)
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({ quiet(); stopSelf() }, 10 * MINUTE)
        return START_NOT_STICKY
    }

    private fun quiet() {
        if (current.isNotEmpty()) Alarms.post(this, current, Alarms.notification(this, current, title, text, true, pills))
        current = ""
    }

    private fun silence() {
        player?.release()
        player = null
        getSystemService(Vibrator::class.java).cancel()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        silence()
        current = ""
        super.onDestroy()
    }

    companion object {
        private const val FOREGROUND = 7
        @Volatile var current = ""
    }
}
