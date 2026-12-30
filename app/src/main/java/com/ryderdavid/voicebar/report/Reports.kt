package com.ryderdavid.voicebar.report

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import com.ryderdavid.voicebar.AppLog
import com.ryderdavid.voicebar.singleWorker
import com.ryderdavid.voicebar.voice.Secrets
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.text.BreakIterator
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.crypto.spec.SecretKeySpec

/**
 * voicebar-e4q6: a report from the phone to the owner's Mac, which files it on GitHub. The Mac's address and
 * the secret that signs reports come from a file put on the phone over a cable or adb ([connect]); the secret
 * can do nothing but hand in reports. A report waits on the phone until the Mac has taken it.
 */
object Reports {
    const val REPO = "ryderdavid/Voicebar"
    const val CONNECT_FILE = "connect.json"
    private const val DRAFT = "draft.txt"
    private const val JOB = 7101
    private const val MAX_TITLE = 80
    private val worker by lazy { singleWorker("reports") }
    private val http by lazy { OkHttpClient.Builder().callTimeout(30, TimeUnit.SECONDS).followRedirects(false).build() }

    // not in backups: a report waiting here has had only the first of its two checks
    private fun folder(context: Context) = File(context.noBackupFilesDir, "reports").apply { mkdirs() }

    /**
     * Where reports go and what signs them, kept together with the keys: a restored settings file can change
     * any setting, and must not be able to send reports somewhere else.
     */
    private class Mac(val address: String, val secret: String)
    private fun mac(context: Context): Mac? = Secrets.get(context, Secrets.REPORTS)?.let { stored ->
        runCatching { JSONObject(stored).let { Mac(it.getString("address"), it.getString("secret")) } }.getOrNull()
    }
    fun address(context: Context): String? = mac(context)?.address
    fun connected(context: Context) = mac(context) != null

    /** Takes in the connection file, if there is one, and removes it. */
    fun connect(context: Context) {
        val file = File(context.getExternalFilesDir(null) ?: return, CONNECT_FILE)
        if (!file.exists()) return
        runCatching {
            val data = JSONObject(file.readText())
            val address = data.getString("address").trimEnd('/')
            require(Uri.parse(address).scheme == "https") { "not https" }
            val secret = data.getString("secret").also { require(it.isNotBlank()) { "no secret" } }
            check(Secrets.put(context, Secrets.REPORTS, JSONObject().put("address", address).put("secret", secret).toString())) { "no keystore" }
            AppLog.log("report", "connected to the Mac")
        }.onFailure { AppLog.log("report", "connection file not usable (${it.javaClass.simpleName})") }
        file.delete()
    }

    /** What was typed in the sheet and not sent yet: as typed, so it stays on the phone and out of backups. */
    fun draft(context: Context): String = File(folder(context), DRAFT).let { f -> if (f.exists()) runCatching { f.readText() }.getOrDefault("") else "" }

    fun keepDraft(context: Context, text: String) {
        val file = File(folder(context), DRAFT)
        val part = File(file.path + ".part")
        if (text.isBlank()) { file.delete(); part.delete(); return }
        runCatching {
            part.writeText(text)
            check(part.renameTo(file)) { "not renamed" }
        }.onFailure { AppLog.log("report", "draft not kept (${it.javaClass.simpleName})") }
    }

    /** What goes with a report: the versions and the screen, nothing typed. */
    fun facts(context: Context): Map<String, String> {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        val c = context.resources.configuration
        return linkedMapOf(
            "Voicebar" to "${info.versionName} (${info.longVersion()})",
            "Android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            "Phone" to "${Build.MANUFACTURER} ${Build.MODEL}",
            "Screen" to "${c.screenWidthDp} × ${c.screenHeightDp} dp",
        )
    }

    private fun android.content.pm.PackageInfo.longVersion() = androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(this)

    /** Keeps the (redacted) [text] and sends it as soon as there's a connection. */
    fun file(context: Context, text: String) {
        val app = context.applicationContext
        val id = UUID.randomUUID().toString()
        val body = JSONObject().put("id", id).put("text", text).put("facts", JSONObject(facts(app) as Map<*, *>)).toString()
        val part = File(folder(app), "$id.part")
        part.writeText(body)
        part.renameTo(File(folder(app), "$id.json"))
        schedule(app)
        worker.execute { sendAll(app) }
    }

    fun waiting(context: Context): List<File> = folder(context).listFiles { f -> f.extension == "json" }.orEmpty().sortedBy { it.lastModified() }

    /** True when nothing waits any more. */
    @Synchronized fun sendAll(context: Context): Boolean {
        val mac = mac(context) ?: return true
        for (file in waiting(context)) {
            val code = runCatching { post(mac.address, mac.secret, file.readText()) }.getOrElse { -1 }
            // 400: the Mac can read it and won't ever take it. It isn't sent again, but kept
            if (code == 202) file.delete() else if (code == 400) file.renameTo(File(file.path + ".refused")) else { AppLog.log("report", "not sent yet ($code)"); return false }
            AppLog.log("report", if (code == 202) "sent" else "refused")
        }
        return true
    }

    private fun post(address: String, secret: String, body: String): Int {
        val stamp = (System.currentTimeMillis() / 1000).toString()
        val request = Request.Builder().url("$address/report")
            .header("X-Voicebar-Time", stamp).header("X-Voicebar-Signature", signature(secret, stamp, body))
            .post(body.toByteArray().toRequestBody("application/json".toMediaType())).build()
        return http.newCall(request).execute().use { it.code }
    }

    fun signature(secret: String, stamp: String, body: String): String = javax.crypto.Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(secret.toByteArray(), "HmacSHA256"))
        doFinal("$stamp\n$body".toByteArray()).joinToString("") { "%02x".format(it) }
    }

    private fun schedule(context: Context) {
        val job = JobInfo.Builder(JOB, ComponentName(context, ReportJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setMinimumLatency(60_000)
            .setBackoffCriteria(5 * 60_000, JobInfo.BACKOFF_POLICY_EXPONENTIAL).build()
        runCatching { context.getSystemService(JobScheduler::class.java).schedule(job) }
    }

    /** After a restart of the phone the job is gone: what still waits gets a new one. */
    fun resume(context: Context) { if (waiting(context).isNotEmpty()) schedule(context) }

    /** The first line; a long one ends at a whole word, with an ellipsis. */
    private fun title(text: String): String {
        val line = text.lineSequence().first().trim()
        if (line.length <= MAX_TITLE) return line
        val space = line.take(MAX_TITLE).indexOfLast { it.isWhitespace() }
        // without a space there's no word to end at: cut between characters, not inside an emoji
        val end = if (space > 0) space else BreakIterator.getCharacterInstance().run { setText(line); preceding(MAX_TITLE) }
        return line.take(end).trimEnd { it.isWhitespace() || it in ".,;:" } + "…"
    }

    /** GitHub's own form, filled in: for a phone that isn't connected to a Mac. */
    fun browser(context: Context, text: String): Intent {
        val body = text + "\n\n" + facts(context).entries.joinToString("\n") { "- ${it.key}: ${it.value}" }
        return Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/$REPO/issues/new").buildUpon()
            .appendQueryParameter("title", title(text)).appendQueryParameter("body", body).build()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

/** Sends what waits once there's a connection. */
class ReportJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Thread { jobFinished(params, !Reports.sendAll(applicationContext)) }.start()
        return true
    }
    override fun onStopJob(params: JobParameters) = true
}
