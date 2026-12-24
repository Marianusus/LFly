package org.sonora.android.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import androidx.annotation.StringRes
import com.google.gson.JsonArray
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.sonora.android.R
import org.sonora.android.api.plainWords
import org.sonora.android.data.NetworkMonitor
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
    /** [reason] is the text for the listener; without an [update] it was the check that failed. */
    data class Failed(@StringRes val reason: Int, val update: AppUpdate? = null) : UpdateState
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
    private const val RELEASES = "https://api.github.com/repos/Marianusus/LFly/releases?per_page=30"
    private const val PREFS = "lfly_updates"
    private const val KEY_LAST_CHECK = "last_check"
    private const val CHECK_EVERY_MS = 5 * 60 * 1000L
    /** How long the answer given in Android's window may take to get here. */
    private const val ANSWER_WAIT_MS = 2_500L
    internal const val ACTION_INSTALL_STATUS = "org.sonora.android.UPDATE_INSTALL_STATUS"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()
    private var checking: Job? = null
    private var checkingByHand = false
    private var installing: Job? = null

    /** An update handed to Android's installer that has not ended yet. */
    private class Handed(val sessionId: Int, val update: AppUpdate) {
        /** Android's window that asks the listener to confirm, once it is ready. */
        var confirm: Intent? = null
        var opened = false
        /** How far the session was when that window opened: it goes further only after a yes. */
        var progress = 0f
    }

    @Volatile
    private var handed: Handed? = null
    private var onScreen = false
    private var inFront = false
    private var cleaned = false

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

    /** LFly comes on screen: old downloads go, and a newer version is looked for. */
    fun onStart(context: Context) {
        onScreen = true
        cleanUp(context.applicationContext)
        checkOnLaunch(context)
    }

    fun onStop() {
        onScreen = false
    }

    /**
     * LFly is in front, with nothing over it. If an update waits for the listener's confirmation,
     * Android's window for it either could not open (they had left LFly during the download: only an
     * app on screen may open one) or was left without an answer: the first opens now, the second is
     * offered again.
     */
    fun onResume(context: Context) {
        inFront = true
        val waiting = handed ?: return
        if (waiting.confirm != null && !waiting.opened) {
            openConfirm(context, waiting)
            return
        }
        scope.launch {
            delay(ANSWER_WAIT_MS)
            if (!inFront || handed !== waiting || _state.value !is UpdateState.Installing || installing?.isActive == true) return@launch
            // After a yes Android's window closes at once and the install goes on behind LFly, which
            // it then closes. A session that is gone has ended: its status is on the way.
            val session = sessionInfo(context, waiting.sessionId) ?: return@launch
            if (waiting.opened && session.progress > waiting.progress) return@launch
            _state.value = UpdateState.Available(waiting.update)
            _promptOnLaunch.value = true
        }
    }

    private fun sessionInfo(context: Context, sessionId: Int): PackageInstaller.SessionInfo? =
        runCatching { context.packageManager.packageInstaller.getSessionInfo(sessionId) }.getOrNull()

    fun onPause() {
        inFront = false
    }

    /** The quiet check whenever the app is opened: silent when nothing is new or offline. */
    private fun checkOnLaunch(context: Context) {
        // An update being downloaded or installed is not looked for again.
        if (_state.value is UpdateState.Downloading || _state.value is UpdateState.Installing) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!checkIsDue(System.currentTimeMillis(), prefs.getLong(KEY_LAST_CHECK, 0L))) return
        check(context, manual = false)
    }

    /** A last check in the future is a clock that was set back since: it counts as none. */
    internal fun checkIsDue(now: Long, last: Long): Boolean = now - last !in 0L until CHECK_EVERY_MS

    /** Looks now. [manual] from Settings: also reports "up to date" and errors. */
    fun check(context: Context, manual: Boolean) {
        if (installing?.isActive == true) return
        if (checking?.isActive == true) {
            // Asked for by hand while the quiet one runs: this one answers.
            if (!manual || checkingByHand) return
            checking?.cancel()
        }
        val app = context.applicationContext
        checkingByHand = manual
        checking = scope.launch {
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
                // A quiet check that fails says nothing, and leaves what an earlier one found.
                if (manual) _state.value = UpdateState.Failed(reasonOf(it))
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
        if (installing?.isActive == true) return
        // Already with Android, which only waits for the listener to confirm.
        handed?.takeIf { it.update.version == update.version }?.let { if (openConfirm(context, it)) return }
        checking?.cancel()
        val app = context.applicationContext
        installing = scope.launch {
            _state.value = UpdateState.Downloading(update, 0f)
            try {
                val apk = File(folder(app), fileName(update.version))
                withContext(Dispatchers.IO) {
                    ApkDownload(client).fetch(update.apkUrl, apk, update.apkSize) { p ->
                        _state.value = UpdateState.Downloading(update, p)
                    }
                }
                // Before the commit: Android may answer it at once.
                _state.value = UpdateState.Installing(update)
                withContext(Dispatchers.IO) { handOver(app, apk, update) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "update failed: ${e.message}")
                _state.value = UpdateState.Failed(reasonOf(e), update)
            }
        }
    }

    /** Android asks the listener to confirm session [sessionId], in the window [confirm]. */
    internal fun onConfirmNeeded(context: Context, sessionId: Int, confirm: Intent) {
        val waiting = handed?.takeIf { it.sessionId == sessionId } ?: return
        waiting.confirm = confirm
        // Off screen Android would not open it, without a word: [onResume] does.
        if (onScreen) openConfirm(context, waiting)
    }

    /** Opens Android's confirmation for [waiting]; false when it cannot, and the update is on offer again. */
    private fun openConfirm(context: Context, waiting: Handed): Boolean {
        val confirm = waiting.confirm ?: return false
        val session = sessionInfo(context, waiting.sessionId)
        if (session != null && runCatching { context.startActivity(confirm) }.isSuccess) {
            if (!waiting.opened) waiting.progress = session.progress
            waiting.opened = true
            _state.value = UpdateState.Installing(waiting.update)
            return true
        }
        // Over, whatever the reason: the next attempt makes a new one.
        Log.w(TAG, "Android's confirmation cannot open (session ${if (session != null) "waiting" else "ended"})")
        handed = null
        _state.value = UpdateState.Available(waiting.update)
        return false
    }

    /** Android's installer ended session [sessionId] without installing it. */
    internal fun onInstallEnded(context: Context, sessionId: Int, status: Int) {
        // Of an attempt that a newer one replaced.
        val ended = handed?.takeIf { it.sessionId == sessionId } ?: return
        handed = null
        _state.value = stateAfter(status, ended.update)
        if (status == PackageInstaller.STATUS_FAILURE_ABORTED) {
            putOff(context, ended.update)
        } else {
            // Maybe the file is at fault: the next attempt downloads it again.
            File(folder(context.applicationContext), fileName(ended.update.version)).delete()
        }
    }

    /** The listener who says no to Android has not met an error: the update is still there. */
    internal fun stateAfter(status: Int, update: AppUpdate): UpdateState = when (status) {
        PackageInstaller.STATUS_FAILURE_ABORTED -> UpdateState.Available(update)
        PackageInstaller.STATUS_FAILURE_STORAGE -> UpdateState.Failed(R.string.update_error_space, update)
        else -> UpdateState.Failed(R.string.update_error_refused, update)
    }

    /** Why a check, a download or the hand-over to Android failed, for the listener. */
    @StringRes
    internal fun reasonOf(error: Throwable, online: Boolean = NetworkMonitor.isOnline.value): Int {
        // The same words from the file system and from the installer, on every Android.
        val full = generateSequence(error) { it.cause }.take(6).any {
            val said = it.message.orEmpty()
            "ENOSPC" in said || "not enough space" in said || "INSTALL_FAILED_INSUFFICIENT_STORAGE" in said
        }
        return if (full) R.string.update_error_space else plainWords(error, R.string.update_error_later, online)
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

    private fun folder(context: Context) = File(context.cacheDir, "updates").apply { mkdirs() }

    private fun fileName(version: String) = "LFly-$version.apk"

    /** Once per run of the app: the APKs of versions already installed are deleted. */
    private fun cleanUp(app: Context) {
        if (cleaned) return
        cleaned = true
        scope.launch(Dispatchers.IO) {
            val current = currentVersion(app)
            folder(app).listFiles()?.filterNot { isNewer(it.name, current) }?.forEach { it.delete() }
        }
    }

    /** Whether [file] is the APK (or what is here of it) of a version above [current]. */
    internal fun isNewer(file: String, current: String): Boolean {
        val version = Regex("""^LFly-(\d+(?:\.\d+)*)\.apk(?:\.part)?$""").find(file)?.groupValues?.get(1) ?: return false
        return compareVersions(version, current) > 0
    }

    private fun handOver(context: Context, apk: File, update: AppUpdate) {
        val installer = context.packageManager.packageInstaller
        // One left from an earlier attempt would keep its copy of the APK.
        handed = null
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            // Too little space fails here, before the copy.
            setSize(apk.length())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
            }
        }
        val sessionId = installer.createSession(params)
        try {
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
                handed = Handed(sessionId, update)
                session.commit(pending.intentSender)
            }
        } catch (e: Exception) {
            handed = null
            runCatching { installer.abandonSession(sessionId) }
            throw e
        }
    }
}

/** Android's installer answers here: it needs the listener's confirmation, or it did not install. */
class InstallStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val sessionId = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)?.let { AppUpdates.onConfirmNeeded(context, sessionId, it) }
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            else -> {
                Log.w("AppUpdates", "not installed: ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "status $status"}")
                AppUpdates.onInstallEnded(context, sessionId, status)
            }
        }
    }
}
