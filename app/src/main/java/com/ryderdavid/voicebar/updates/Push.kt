package com.ryderdavid.voicebar.updates

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.edit
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.ryderdavid.voicebar.AppLog
import com.ryderdavid.voicebar.GboardButtonService
import com.ryderdavid.voicebar.Prefs
import com.ryderdavid.voicebar.R
import com.ryderdavid.voicebar.SettingsActivity
import com.ryderdavid.voicebar.report.Reports

/**
 * voicebar-e4q6: hears about releases through Firebase Cloud Messaging. It joins a topic, so no address of this phone
 * is kept anywhere of ours. Off unless the phone reports to the owner's Mac or the switch in Settings is on, and
 * then Firebase isn't even started.
 */
object Push {
    private const val TOPIC = "releases"

    fun wanted(context: Context) = Prefs.get(context).getBoolean(Prefs.UPDATE_NEWS, Reports.connected(context))
    /** Builds without the Firebase file (anyone else's) can't. */
    fun possible(context: Context) = context.getString(R.string.fcm_app_id).isNotBlank() && context.packageName == "com.ryderdavid.voicebar"

    fun set(context: Context, on: Boolean) {
        Prefs.get(context).edit { putBoolean(Prefs.UPDATE_NEWS, on) }
        if (on) start(context) else if (possible(context)) runCatching {
            app(context)
            @Suppress("DEPRECATION")
            FirebaseMessaging.getInstance().apply { isAutoInitEnabled = false; unsubscribeFromTopic(TOPIC); deleteToken() }
        }
    }

    fun start(context: Context) {
        if (!possible(context) || !wanted(context)) return
        runCatching {
            app(context)
            FirebaseMessaging.getInstance().apply {
                isAutoInitEnabled = true
                subscribeToTopic(TOPIC).addOnCompleteListener { AppLog.log("updates", if (it.isSuccessful) "listening for releases" else "can't listen for releases yet") }
            }
        }.onFailure { AppLog.log("updates", "no push (${it.javaClass.simpleName})") }
    }

    private fun app(context: Context) {
        val app = context.applicationContext
        if (FirebaseApp.getApps(app).isNotEmpty()) return
        FirebaseApp.initializeApp(app, FirebaseOptions.Builder()
            .setApplicationId(app.getString(R.string.fcm_app_id)).setApiKey(app.getString(R.string.fcm_api_key))
            .setProjectId(app.getString(R.string.fcm_project_id)).setGcmSenderId(app.getString(R.string.fcm_sender_id)).build())
    }
}

class PushService : FirebaseMessagingService() {
    override fun onMessageReceived(message: RemoteMessage) {
        val installed = UpdateNotice.installed(this)
        // one already on its way, or a goodbye that never arrived, must not get past the switch
        val release = if (Push.wanted(this)) Release.offered(message.data, installed) else null
        AppLog.log("updates", "push: ${release?.version ?: "nothing to offer"}")
        if (release != null) UpdateNotice.offer(this, release)
    }
    /** Firebase knows this phone under a new address (after a restore, say): join the topic again. It has two names for that. */
    override fun onRegistered(id: String) = Push.start(this)
    @Deprecated("Deprecated in Java") override fun onNewToken(token: String) = Push.start(this)
}

/** The notifications: a release is there, and the way back when Android switched the keyboard during an update. */
object UpdateNotice {
    private const val CHANNEL = "updates"
    private const val OFFER = 7201
    private const val BACK = 7202
    const val LATER = "com.ryderdavid.voicebar.UPDATE_LATER"

    fun installed(context: Context): String = context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()

    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java).also {
        it.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.update_channel), NotificationManager.IMPORTANCE_DEFAULT))
    }

    fun offer(context: Context, release: Release) {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val look = PendingIntent.getActivity(context, 1, UpdateActivity.intent(context, release), flags)
        val go = PendingIntent.getActivity(context, 2, UpdateActivity.intent(context, release).putExtra(UpdateActivity.GO, true), flags)
        val later = PendingIntent.getBroadcast(context, 3, Intent(LATER).setClass(context, UpdateReceiver::class.java), flags)
        manager(context).notify(OFFER, NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(context.getString(R.string.update_offer, release.version))
            .setContentText(release.note.ifBlank { context.getString(R.string.update_offer_text) })
            .setStyle(NotificationCompat.BigTextStyle().bigText(release.note.ifBlank { context.getString(R.string.update_offer_text) }))
            .setContentIntent(look).setAutoCancel(true)
            .addAction(0, context.getString(R.string.update_now), go)
            .addAction(0, context.getString(R.string.update_later), later)
            .build())
    }

    fun clear(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(OFFER)

    private fun chosen(context: Context) =
        Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)?.startsWith("${context.packageName}/") == true

    /** Just before the update is installed: what Android may turn off. */
    fun remember(context: Context) = Prefs.get(context).edit(commit = true) {
        putInt(Prefs.BEFORE_UPDATE, (if (chosen(context)) 1 else 0) or (if (GboardButtonService.isEnabled(context)) 2 else 0))
    }

    /** After it: says so when something was turned off. */
    fun wayBack(context: Context) {
        val before = Prefs.get(context).getInt(Prefs.BEFORE_UPDATE, 0)
        Prefs.get(context).edit { remove(Prefs.BEFORE_UPDATE) }
        clear(context)
        val lost = (before and 1 != 0 && !chosen(context)) || (before and 2 != 0 && !GboardButtonService.isEnabled(context))
        AppLog.log("updates", "updated to ${installed(context)}${if (lost) "; Android switched the keyboard or its button off" else ""}")
        if (!lost) return
        val open = PendingIntent.getActivity(context, 4, Intent(context, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        manager(context).notify(BACK, NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_monochrome).setAutoCancel(true).setContentIntent(open)
            .setContentTitle(context.getString(R.string.update_back)).setContentText(context.getString(R.string.update_back_text)).build())
    }
}

class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            UpdateNotice.LATER -> Updater.later(context)
            Updater.STATUS -> Updater.status(context, intent)
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                // Android settles the keyboard a moment after the app is replaced
                val pending = goAsync()
                Thread { try { Thread.sleep(4000); UpdateNotice.wayBack(context.applicationContext) } finally { pending.finish() } }.start()
            }
        }
    }
}
