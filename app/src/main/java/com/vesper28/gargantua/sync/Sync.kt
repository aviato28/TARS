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

    private fun download(token: String, name: String, to: File, raw: Boolean = false) {
        val c = open(if (raw) name else path(name), token)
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

    private suspend fun lookUp(store: Store, token: String) {
        store.dao.all().filter { !it.deleted && (it.kind == "watch" || it.kind == "book") && it.json().optInt("found") == 0 }.forEach { item ->
            val q = URLEncoder.encode(item.title, "UTF-8")
            val found = call("/v1/find?type=${item.kind}&q=$q", token).optJSONArray("results").objects().take(3)
            apply(store, token, item.id, found, notify = false)
        }
    }

    /** Takes the first of [matches] for a title and keeps the rest for "Not this one". */
    private suspend fun apply(store: Store, token: String, id: String, matches: List<JSONObject>, notify: Boolean = true) {
        val best = matches.firstOrNull()
        var poster = ""
        best?.str("poster")?.takeIf { it.isNotEmpty() }?.let { url ->
            val name = "poster-" + Integer.toHexString(url.hashCode()) + ".jpg"
            if (!store.file(name).exists()) download(token, "/v1/art?url=" + URLEncoder.encode(url, "UTF-8"), store.file(name), raw = true)
            if (store.file(name).exists()) poster = name
        }
        store.update(id, notify = notify) { o ->
            o.put("found", if (best == null) 2 else 1).put("poster", poster).put("matches", JSONArray(matches))
            listOf("year", "type", "by", "imdb").forEach { o.put(it, best?.str(it).orEmpty()) }
        }
    }

    /** "Not this one", or a tap on another match. */
    suspend fun choose(context: Context, id: String, matches: List<JSONObject>) = withContext(Dispatchers.IO) {
        runCatching { apply(Store(context), token(context), id, matches) }
        Unit
    }

    /** Asks the server to read the carriers again. Quiet when it can't. */
    suspend fun refresh(context: Context, id: String) = withContext(Dispatchers.IO) {
        runCatching {
            if (!prefs(context).getBoolean("approved", false)) return@runCatching
            call("/v1/refresh", token(context), JSONObject().apply { if (id.isNotEmpty()) put("id", id) })
        }
        runCatching { run(context) }
        Unit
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

            // New titles get their poster. An older server has no lookup: they simply wait.
            runCatching { lookUp(store, token) }

            val dirty = store.dao.dirty()
            dirty.forEach { item ->
                if (!item.deleted) {
                    val mimes = item.json().optJSONArray("files").objects().associate { it.str("name") to it.str("mime") }
                    Logic.filesOf(item).forEach { name ->
                        val file = store.file(name)
                        if (file.exists()) upload(token, file, mimes[name].orEmpty().ifEmpty { "application/octet-stream" })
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
