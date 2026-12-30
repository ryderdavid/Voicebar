package com.ryderdavid.voicebar.updates

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.IntentCompat
import androidx.core.content.pm.PackageInfoCompat
import com.ryderdavid.voicebar.AppLog
import com.ryderdavid.voicebar.report.Reports
import com.ryderdavid.voicebar.singleWorker
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/** Looks for, downloads and installs a release. Lives as long as the process, so the sheet can be closed meanwhile. */
object Updater {
    const val STATUS = "com.ryderdavid.voicebar.UPDATE_STATUS"
    private const val VERSION = "version"

    sealed class State {
        data object Looking : State()
        data object Current : State()
        data class Ready(val release: Release) : State()
        data class Loading(val release: Release, val share: Float) : State()
        data class Installing(val release: Release) : State()
        /** Android wants its own yes; [ask] opens its question, as often as needed. */
        data class Asking(val release: Release, val ask: Intent) : State()
        data class Failed(val release: Release?) : State()
    }

    var state by mutableStateOf<State>(State.Looking); private set
    private val ui by lazy { Handler(Looper.getMainLooper()) }
    private val worker by lazy { singleWorker("updates") }
    private val http by lazy { OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build() }
    private fun show(s: State) { ui.post { state = s } }
    private val busy get() = state is State.Loading || state is State.Installing

    /** The sheet is on screen, so Android's question can come up over it. */
    var visible = false

    /** While Android's question for this very release is open, that stays; a newer release takes its place. */
    fun offer(release: Release) { if (!busy && (state as? State.Asking)?.release?.version != release.version) state = State.Ready(release) }

    /** "Later": a question that wasn't answered isn't kept, so the next offer starts afresh. */
    fun later(context: Context) {
        UpdateNotice.clear(context)
        (state as? State.Asking)?.let { state = State.Ready(it.release) }
    }

    /** Asks GitHub for the newest release (a push can get lost). */
    fun look(context: Context) {
        if (busy) return
        state = State.Looking
        val installed = UpdateNotice.installed(context)
        worker.execute {
            runCatching {
                val request = Request.Builder().url("https://api.github.com/repos/${Reports.REPO}/releases/latest").header("Accept", "application/vnd.github+json").build()
                http.newCall(request).execute().use { r ->
                    check(r.isSuccessful) { "HTTP ${r.code}" }
                    val data = JSONObject(r.body!!.string())
                    Release.of(data.getString("tag_name").removePrefix("v"), data.optString("body").lineSequence().firstOrNull())
                }
            }.onSuccess { show(if (it != null && it.newerThan(installed)) State.Ready(it) else State.Current) }
                .onFailure { AppLog.log("updates", "can't look (${it.javaClass.simpleName})"); show(State.Failed(null)) }
        }
    }

    fun start(context: Context, release: Release) {
        if (busy) return
        val app = context.applicationContext
        state = State.Loading(release, 0f)
        UpdateNotice.clear(app)
        worker.execute {
            runCatching {
                val file = download(app, release)
                check(fits(app, file)) { "not a newer Voicebar" }
                show(State.Installing(release))
                install(app, file, release)
            }.onFailure { AppLog.log("updates", "update failed (${it.javaClass.simpleName}: ${it.message?.take(80)})"); show(State.Failed(release)) }
        }
    }

    private fun download(context: Context, release: Release): File {
        val folder = File(context.cacheDir, "update").apply { deleteRecursively(); mkdirs() }
        val file = File(folder, release.apk)
        http.newCall(Request.Builder().url(release.address).build()).execute().use { r ->
            check(r.isSuccessful) { "HTTP ${r.code}" }
            val body = r.body!!
            val size = body.contentLength()
            var done = 0L
            var shown = 0L
            file.outputStream().use { out ->
                val buffer = ByteArray(1 shl 16)
                val from = body.byteStream()
                while (true) {
                    val n = from.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    done += n
                    if (size > 0 && done - shown > size / 100) { shown = done; show(State.Loading(release, done.toFloat() / size)) }
                }
            }
            check(size <= 0 || done == size) { "cut short" }
        }
        return file
    }

    /** Voicebar itself and newer than this one. (That the same key signed it, Android checks when installing.) */
    private fun fits(context: Context, file: File): Boolean {
        val pm = context.packageManager
        val new = pm.getPackageArchiveInfo(file.path, 0) ?: return false
        return new.packageName == context.packageName &&
            PackageInfoCompat.getLongVersionCode(new) > PackageInfoCompat.getLongVersionCode(pm.getPackageInfo(context.packageName, 0))
    }

    private fun install(context: Context, file: File, release: Release) {
        UpdateNotice.remember(context)
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(file.length())
            // once Voicebar has updated itself, Android needn't ask a second time after "Update"
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("voicebar", 0, file.length()).use { out -> file.inputStream().use { it.copyTo(out) }; session.fsync(out) }
            // Android fills in the result, so this one has to be mutable; it names our own receiver
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            session.commit(PendingIntent.getBroadcast(context, id, Intent(STATUS).setClass(context, UpdateReceiver::class.java).putExtra(VERSION, release.version), flags).intentSender)
        }
        file.delete()
    }

    private val release get() = when (val s = state) { is State.Installing -> s.release; is State.Asking -> s.release; else -> null }

    /** Opens Android's question (again: it may have been missed or closed). */
    fun confirm(context: Context) {
        val s = state as? State.Asking ?: return
        UpdateNotice.clear(context)
        runCatching { context.startActivity(Intent(s.ask).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { AppLog.log("updates", "Android's question didn't open (${it.javaClass.simpleName})"); state = State.Failed(s.release) }
    }

    internal fun status(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val ask = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                val release = release ?: Release.of(intent.getStringExtra(VERSION))
                if (ask == null || release == null) { state = State.Failed(release); return }
                state = State.Asking(release, ask)
                // Android opens nothing over other apps for us, and doesn't say so: then a notification leads back here
                if (visible) confirm(context) else UpdateNotice.offer(context, release)
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            else -> {
                AppLog.log("updates", "Android didn't install it ($status)")
                val release = release ?: Release.of(intent.getStringExtra(VERSION))
                // "no" to Android's question is an answer, not a failure
                state = if (status == PackageInstaller.STATUS_FAILURE_ABORTED && release != null) State.Ready(release) else State.Failed(release)
            }
        }
    }
}
