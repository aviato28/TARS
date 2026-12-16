package app.tars.update

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.tars.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class UpdateInfo(val versionName: String, val notes: String, val apkUrl: String, val sizeBytes: Long)

/** Reads this (public) repo's latest GitHub release; no token needed. */
object UpdateChecker {
    fun fetchLatest(): UpdateInfo? {
        val c = URL("https://api.github.com/repos/${BuildConfig.GITHUB_REPO}/releases/latest").openConnection() as HttpURLConnection
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.connectTimeout = 15_000; c.readTimeout = 15_000
        try {
            if (c.responseCode !in 200..299) throw java.io.IOException("GitHub said ${c.responseCode}")
            val json = JSONObject(c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) })
            val assets = json.getJSONArray("assets")
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.getString("name").endsWith(".apk")) {
                    return UpdateInfo(
                        json.getString("tag_name").removePrefix("v"), json.optString("body", ""),
                        a.getString("browser_download_url"), a.getLong("size"),
                    )
                }
            }
            return null
        } finally { c.disconnect() }
    }

    /** True if [remote] ("X.Y.Z") is newer than [current]. */
    fun isNewer(remote: String, current: String): Boolean {
        val r = remote.split(".").map { it.toIntOrNull() ?: 0 }
        val c = current.split(".").map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(r.size, c.size)) {
            val rv = r.getOrElse(i) { 0 }; val cv = c.getOrElse(i) { 0 }
            if (rv != cv) return rv > cv
        }
        return false
    }
}

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val info: UpdateInfo) : UpdateState
    data class Downloading(val progress: Float) : UpdateState
    data class Failed(val message: String) : UpdateState
}

class UpdateViewModel(app: Application) : AndroidViewModel(app) {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state
    val currentVersion: String = BuildConfig.VERSION_NAME

    /** [quiet]: on launch, stay silent unless an update exists (offline is normal). */
    fun check(quiet: Boolean = false) {
        if (_state.value is UpdateState.Checking || _state.value is UpdateState.Downloading) return
        viewModelScope.launch {
            if (!quiet) _state.value = UpdateState.Checking
            try {
                val info = withContext(Dispatchers.IO) { UpdateChecker.fetchLatest() }
                _state.value = when {
                    info != null && UpdateChecker.isNewer(info.versionName, currentVersion) -> UpdateState.Available(info)
                    quiet -> UpdateState.Idle
                    info == null -> UpdateState.Failed("No release found")
                    else -> UpdateState.UpToDate
                }
            } catch (e: Exception) {
                _state.value = if (quiet) UpdateState.Idle else UpdateState.Failed(e.message ?: "Couldn't check")
            }
        }
    }

    fun install(info: UpdateInfo) {
        val ctx = getApplication<Application>()
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            ctx.startActivity(
                Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            _state.value = UpdateState.Failed("Allow TARS to install apps, then tap Install again")
            return
        }
        viewModelScope.launch {
            _state.value = UpdateState.Downloading(0f)
            try {
                val file = withContext(Dispatchers.IO) { download(ctx.cacheDir, info) }
                val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
                ctx.startActivity(Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                })
                _state.value = UpdateState.Available(info)
            } catch (e: Exception) {
                _state.value = UpdateState.Failed(e.message ?: "Download failed")
            }
        }
    }

    private fun download(dir: File, info: UpdateInfo): File {
        val out = File(dir, "tars-update.apk")
        val c = URL(info.apkUrl).openConnection() as HttpURLConnection // follows GitHub's redirect
        c.connectTimeout = 15_000; c.readTimeout = 30_000
        try {
            check(c.responseCode in 200..299) { "Server returned ${c.responseCode}" }
            var done = 0L
            c.inputStream.use { input ->
                out.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf); if (n < 0) break
                        o.write(buf, 0, n); done += n
                        if (info.sizeBytes > 0) _state.value = UpdateState.Downloading(done.toFloat() / info.sizeBytes)
                    }
                }
            }
        } finally { c.disconnect() }
        return out
    }
}
