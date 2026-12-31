package com.vesper28.gargantua.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.vesper28.gargantua.alarm.Alarms
import com.vesper28.gargantua.data.Logic
import com.vesper28.gargantua.data.Store
import com.vesper28.gargantua.data.objects
import com.vesper28.gargantua.data.str
import com.vesper28.gargantua.widget.refreshWidget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

/** The one place the server address lives. */
const val SERVER = "https://gargantua.nbansal28.com"

data class SyncState(val code: String = "", val approved: Boolean = false, val lastSync: Long = 0)

object Sync {
    val state = MutableStateFlow(SyncState())
    private val running = Mutex()

    private fun prefs(c: Context) = c.getSharedPreferences("sync", Context.MODE_PRIVATE)

    fun load(c: Context) {
        val p = prefs(c)
        state.value = SyncState(p.getString("code", "")!!, p.getBoolean("approved", false), p.getLong("last", 0))
    }

    private fun token(c: Context): String = prefs(c).getString("token", null) ?: ByteArray(32)
        .also { SecureRandom().nextBytes(it) }
        .joinToString("") { "%02x".format(it) }
        .also { prefs(c).edit().putString("token", it).commit() }

    private fun open(path: String, token: String?, method: String = "GET"): HttpURLConnection {
        val c = URL(SERVER + path).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = 10_000
        c.readTimeout = 30_000
        c.instanceFollowRedirects = false
        if (token != null) c.setRequestProperty("Authorization", "Bearer $token")
        return c
    }

    private fun call(path: String, token: String?, body: JSONObject? = null): JSONObject {
        val c = open(path, token, if (body == null) "GET" else "POST")
        try {
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            check(c.responseCode in 200..299) { "Server said ${c.responseCode}" }
            return JSONObject(c.inputStream.use { it.readBytes().decodeToString() })
        } finally {
            c.disconnect()
        }
    }

    private fun path(name: String) = "/v1/files/" + URLEncoder.encode(name, "UTF-8").replace("+", "%20")

    private fun download(token: String, name: String, to: File) {
        val c = open(path(name), token)
        try {
            if (c.responseCode !in 200..299) return
            val part = File(to.path + ".part")
            c.inputStream.use { input -> part.outputStream().use { input.copyTo(it) } }
            part.renameTo(to)
        } finally {
            c.disconnect()
        }
    }

    private fun upload(token: String, f: File, mime: String) {
        val c = open(path(f.name), token, "PUT")
        try {
            c.doOutput = true
            c.setFixedLengthStreamingMode(f.length())
            c.setRequestProperty("Content-Type", mime)
            f.inputStream().use { input -> c.outputStream.use { input.copyTo(it) } }
            check(c.responseCode in 200..299) { "Upload failed ${c.responseCode}" }
        } finally {
            c.disconnect()
        }
    }

    /** Throws on any network trouble; the worker retries later without saying anything. */
    suspend fun run(context: Context) = running.withLock {
        withContext(Dispatchers.IO) {
            val store = Store(context)
            store.seed()
            val p = prefs(context)
            val token = token(context)

            if (!p.getBoolean("approved", false)) {
                val r = call("/v1/register", null, JSONObject().put("token", token))
                p.edit().putString("code", r.str("code")).putBoolean("approved", r.str("status") == "approved").apply()
                load(context)
                if (r.str("status") != "approved") return@withContext
            }

            // Pull first, so ticks merge before anything is pushed.
            var more = true
            while (more) {
                val r = call("/v1/items?since=${p.getLong("cursor", 0)}", token)
                val incoming = r.optJSONArray("items").objects().mapNotNull { Logic.fromJson(it) }
                Store.lock.withLock {
                    // The first real content from the server replaces the starter content.
                    if (!p.getBoolean("replaced", false) && incoming.any { it.kind == "page" && !it.deleted }) {
                        store.dao.dropSeed(incoming.map { it.id })
                        p.edit().putBoolean("replaced", true).apply()
                    }
                    incoming.forEach { store.dao.put(Logic.merge(store.dao.get(it.id), it)) }
                }
                p.edit().putLong("cursor", r.optLong("cursor", p.getLong("cursor", 0))).apply()
                more = r.optBoolean("more") && incoming.isNotEmpty()
            }

            // Fetch files ahead, so pictures open in airplane mode. Failures are retried next time.
            store.dao.all().filter { !it.deleted }.flatMap { Logic.filesOf(it) }.distinct()
                .filter { !store.file(it).exists() }
                .forEach { runCatching { download(token, it, store.file(it)) } }

            val dirty = store.dao.dirty()
            dirty.forEach { item ->
                if (item.kind == "drop" && !item.deleted) {
                    item.json().optJSONArray("files").objects().forEach { f ->
                        val file = store.file(f.str("name"))
                        if (file.exists()) upload(token, file, f.str("mime").ifEmpty { "application/octet-stream" })
                    }
                }
            }
            dirty.chunked(50).forEach { batch ->
                call("/v1/items", token, JSONObject().put("items", JSONArray().apply { batch.forEach { put(Logic.toJson(it)) } }))
                Store.lock.withLock {
                    batch.forEach { sent ->
                        val now = store.dao.get(sent.id)
                        if (now != null && now.updatedAt == sent.updatedAt) store.dao.put(now.copy(dirty = false))
                    }
                }
            }
            p.edit().putLong("last", System.currentTimeMillis()).apply()
            load(context)
            Alarms.rearm(context)
            Alarms.parcels(context)
            refreshWidget(context)
        }
    }
}

class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        Sync.run(applicationContext)
        Result.success()
    } catch (e: Exception) {
        // A server that is not up yet is normal. Try again later, quietly.
        if (runAttemptCount < 3) Result.retry() else Result.success()
    }

    companion object {
        private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        fun now(c: Context) {
            WorkManager.getInstance(c).enqueueUniqueWork(
                "sync", ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(online).build(),
            )
        }

        fun schedule(c: Context) {
            WorkManager.getInstance(c).enqueueUniquePeriodicWork(
                "sync-periodic", ExistingPeriodicWorkPolicy.UPDATE,
                PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES).setConstraints(online).build(),
            )
        }
    }
}
