package org.sonora.android.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import com.google.gson.JsonArray
import com.google.gson.JsonParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** A newer LFly on GitHub: its version, its notes and the APK that fits this phone. */
data class AppUpdate(
    val version: String,
    val notes: String,
    val apkUrl: String,
    val apkSize: Long,
    val pageUrl: String,
)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val update: AppUpdate) : UpdateState
    data class Downloading(val update: AppUpdate, val progress: Float) : UpdateState
    /** Handed to Android's installer, which asks the listener to confirm. */
    data class Installing(val update: AppUpdate) : UpdateState
    data class Failed(val message: String, val update: AppUpdate? = null) : UpdateState
}

/**
 * Checks LFly's GitHub releases for a newer version and installs it through Android's own
 * installer (PackageInstaller): the APK is downloaded in the app and the system asks to confirm.
 * An update installs over this one only when it is signed with the same key (the release builds).
 *
 * It looks every time the app is opened or brought back (at most every [CHECK_EVERY_MS], which
 * keeps GitHub's limit of 60 requests an hour for the phone far away). A version the listener put
 * off with "Più tardi" is not offered again until the app is started anew (Settings › Info still
 * finds it).
 */
object AppUpdates {
    private const val TAG = "AppUpdates"
    private const val RELEASES = "https://api.github.com/repos/Marianusus/LFly/releases?per_page=15"
    private const val PREFS = "lfly_updates"
    private const val KEY_LAST_CHECK = "last_check"
    private const val CHECK_EVERY_MS = 5 * 60 * 1000L
    internal const val ACTION_INSTALL_STATUS = "org.sonora.android.UPDATE_INSTALL_STATUS"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()
    private var job: Job? = null

    /** The version put off with "Più tardi", for as long as this run of the app lasts. */
    @Volatile
    private var putOffVersion: String? = null

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    /** Whether the launch prompt may show the found update (not put off by the listener). */
    private val _promptOnLaunch = MutableStateFlow(false)
    val promptOnLaunch: StateFlow<Boolean> = _promptOnLaunch.asStateFlow()

    fun currentVersion(context: Context): String =
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "0"

    /** The quiet check whenever the app is opened: silent when nothing is new or offline. */
    fun checkOnLaunch(context: Context) {
        // An update being downloaded or installed is not looked for again.
        if (_state.value is UpdateState.Downloading || _state.value is UpdateState.Installing) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (now - prefs.getLong(KEY_LAST_CHECK, 0L) < CHECK_EVERY_MS) return
        check(context, manual = false)
    }

    /** Looks now. [manual] from Settings: also reports "up to date" and errors. */
    fun check(context: Context, manual: Boolean) {
        if (job?.isActive == true) return
        val app = context.applicationContext
        job = scope.launch {
            if (manual) _state.value = UpdateState.Checking
            val result = withContext(Dispatchers.IO) { runCatching { fetchLatest(currentVersion(app)) } }
            val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            result.onSuccess { update ->
                prefs.edit().putLong(KEY_LAST_CHECK, System.currentTimeMillis()).apply()
                if (update == null) {
                    _state.value = if (manual) UpdateState.UpToDate else UpdateState.Idle
                } else {
                    _state.value = UpdateState.Available(update)
                    _promptOnLaunch.value = manual || putOffVersion != update.version
                }
            }.onFailure {
                Log.w(TAG, "update check failed: ${it.message}")
                _state.value = if (manual) UpdateState.Failed(it.message ?: "") else UpdateState.Idle
            }
        }
    }

    /** "Più tardi": not offered again until the app is started anew. */
    @Suppress("UNUSED_PARAMETER")
    fun putOff(context: Context, update: AppUpdate) {
        putOffVersion = update.version
        _promptOnLaunch.value = false
    }

    /** Downloads [update] and hands it to Android's installer. */
    fun install(context: Context, update: AppUpdate) {
        if (job?.isActive == true) return
        val app = context.applicationContext
        job = scope.launch {
            _state.value = UpdateState.Downloading(update, 0f)
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val apk = File(File(app.cacheDir, "updates").apply { mkdirs() }, "LFly-${update.version}.apk")
                    download(update.apkUrl, apk) { p -> _state.value = UpdateState.Downloading(update, p) }
                    commitInstall(app, apk)
                    apk.delete()
                }
            }
            _state.value = result.fold(
                onSuccess = { UpdateState.Installing(update) },
                onFailure = { UpdateState.Failed(it.message ?: "", update) }
            )
        }
    }

    internal fun onInstallFailed(message: String) {
        val update = (state.value as? UpdateState.Installing)?.update
        _state.value = UpdateState.Failed(message, update)
    }

    private fun fetchLatest(current: String): AppUpdate? {
        val request = Request.Builder()
            .url(RELEASES)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "LFly-Android")
            .build()
        val body = client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("GitHub HTTP ${response.code}")
            response.body?.string().orEmpty()
        }
        return pickUpdate(JsonParser.parseString(body).asJsonArray, current, Build.SUPPORTED_ABIS.toList())
    }

    /**
     * The newest phone release above [current] with an APK for these [abis]: tags "v1.9", "v1.9.1"
     * (the computer's "desktop-v…" releases, drafts and pre-releases are not for the phone).
     */
    internal fun pickUpdate(releases: JsonArray, current: String, abis: List<String>): AppUpdate? {
        val arm64 = abis.firstOrNull() == "arm64-v8a"
        return releases.mapNotNull { element ->
            val release = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            if (release.get("draft")?.asBoolean == true || release.get("prerelease")?.asBoolean == true) return@mapNotNull null
            val tag = release.get("tag_name")?.asString ?: return@mapNotNull null
            val version = Regex("""^v(\d+(?:\.\d+)*)$""").find(tag)?.groupValues?.get(1) ?: return@mapNotNull null
            if (compareVersions(version, current) <= 0) return@mapNotNull null
            val apks = release.getAsJsonArray("assets")?.mapNotNull { it.takeIf { a -> a.isJsonObject }?.asJsonObject }
                ?.filter { it.get("name")?.asString?.endsWith(".apk") == true }
                .orEmpty()
            // The small arm64 build on arm64 phones, the universal one elsewhere.
            val apk = (if (arm64) apks.firstOrNull { it.get("name").asString.contains("arm64") } else null)
                ?: apks.firstOrNull { !it.get("name").asString.contains("arm64") }
                ?: return@mapNotNull null
            AppUpdate(
                version = version,
                notes = release.get("body")?.takeIf { !it.isJsonNull }?.asString.orEmpty(),
                apkUrl = apk.get("browser_download_url").asString,
                apkSize = apk.get("size")?.asLong ?: 0L,
                pageUrl = release.get("html_url")?.asString.orEmpty(),
            )
        }.maxWithOrNull { a, b -> compareVersions(a.version, b.version) }
    }

    /** "1.10" > "1.9" > "1.8.1" > "1.8": numbers compared part by part. */
    internal fun compareVersions(a: String, b: String): Int {
        val x = a.split('.', '-').mapNotNull { it.toIntOrNull() }
        val y = b.split('.', '-').mapNotNull { it.toIntOrNull() }
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 })
            if (d != 0) return d
        }
        return 0
    }

    private fun download(url: String, target: File, onProgress: (Float) -> Unit) {
        val partial = File(target.path + ".part")
        client.newCall(Request.Builder().url(url).header("User-Agent", "LFly-Android").build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.body ?: throw IOException("Empty download")
            val total = body.contentLength()
            body.byteStream().use { input ->
                partial.outputStream().use { output ->
                    val buffer = ByteArray(128 * 1024)
                    var done = 0L
                    var lastReport = 0f
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        done += read
                        if (total > 0) {
                            val p = done.toFloat() / total
                            if (p - lastReport >= 0.01f) {
                                lastReport = p
                                onProgress(p)
                            }
                        }
                    }
                }
            }
        }
        if (!partial.renameTo(target)) throw IOException("Cannot save the update")
    }

    private fun commitInstall(context: Context, apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
            }
        }
        val sessionId = installer.createSession(params)
        installer.openSession(sessionId).use { session ->
            apk.inputStream().use { input ->
                session.openWrite("lfly.apk", 0, apk.length()).use { output ->
                    input.copyTo(output)
                    session.fsync(output)
                }
            }
            val intent = Intent(context, InstallStatusReceiver::class.java).setAction(ACTION_INSTALL_STATUS)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
            val pending = PendingIntent.getBroadcast(context, sessionId, intent, flags)
            session.commit(pending.intentSender)
        }
    }
}

/** Android's installer answers here: it needs the listener's confirmation, or it failed. */
class InstallStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)?.let { context.startActivity(it) }
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            else -> {
                val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "status $status"
                Log.w("AppUpdates", "install failed: $message")
                AppUpdates.onInstallFailed(message)
            }
        }
    }
}
