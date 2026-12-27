package com.ryderdavid.voicebar.extensions

import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.ryderdavid.voicebar.AppLog

/**
 * voicebar-f11u: looks for a one-time code in each new notification while the Passcodes extension is
 * on (off, it returns before reading anything). Nothing of a notification is logged or kept but the code.
 */
class PasscodeListener : NotificationListenerService() {
    override fun onListenerConnected() {
        // what arrived while VoiceBar wasn't running
        if (on()) runCatching { activeNotifications?.forEach(::look) }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) { if (sbn != null && on()) look(sbn) }

    private fun on() = Extensions.of(this).enabled(Manifest.PASSCODES)

    private fun look(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName || sbn.isOngoing) return
        if (System.currentTimeMillis() - sbn.postTime >= Passcodes.KEEP_MS) return
        runCatching {
            val (text, at) = read(sbn.notification.extras, sbn.postTime)
            if (hiddenText?.let { it in text } == true) {
                AppLog.log("passcodes", "Android hid a notification's contents (${sbn.packageName})")
                Passcodes.hidden()
                return
            }
            val code = PasscodeFinder.find(text) ?: return
            val name = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString() }
                .getOrDefault(sbn.packageName)
            if (Passcodes.add(Passcodes.Code(code, sbn.packageName, name, at))) AppLog.log("passcodes", "a code arrived (${sbn.packageName})")
        }.onFailure { AppLog.log("passcodes", "notification unreadable: ${it.javaClass.simpleName}") }
    }

    companion object {
        /** What Android puts in place of a notification it hides (Android 15+), in the phone's language. */
        private val hiddenText: String? by lazy {
            val r = Resources.getSystem()
            r.getIdentifier("redacted_notification_message", "string", "android").takeIf { it != 0 }?.let { runCatching { r.getString(it) }.getOrNull() }
        }

        /** A notification's words and when they arrived: of a conversation, only the newest message. */
        internal fun read(extras: Bundle, posted: Long): Pair<String, Long> {
            val title = extras.getCharSequence(Notification.EXTRA_TITLE)
            @Suppress("DEPRECATION")
            val message = if (Build.VERSION.SDK_INT < 30) null else extras.getParcelableArray(Notification.EXTRA_MESSAGES)
                ?.let { Notification.MessagingStyle.Message.getMessagesFromBundleArray(it) }?.maxByOrNull { it.timestamp }
            if (message?.text != null) return "${message.text}" to (message.timestamp.takeIf { it > 0 } ?: posted)
            val parts = listOf(title, extras.getCharSequence(Notification.EXTRA_TEXT), extras.getCharSequence(Notification.EXTRA_BIG_TEXT)) +
                extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES).orEmpty().take(1)
            return parts.filterNotNull().map { it.toString() }.distinct().joinToString("\n") to posted
        }

        fun component(context: Context) = ComponentName(context, PasscodeListener::class.java)

        /** Notification access is given. */
        fun allowed(context: Context): Boolean = Build.VERSION.SDK_INT >= 27 &&
            context.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(component(context))

        /** Android shows us codes: always before 15, and after only once allowed over adb. */
        fun seesCodes(context: Context): Boolean = Build.VERSION.SDK_INT < 35 || runCatching {
            context.getSystemService(AppOpsManager::class.java)
                .unsafeCheckOpNoThrow("android:receive_sensitive_notifications", Process.myUid(), context.packageName) == AppOpsManager.MODE_ALLOWED
        }.getOrDefault(false)

        /** Android's page for giving this listener notification access (the whole list before Android 11). */
        fun openAccess(context: Context) {
            val list = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            val own = if (Build.VERSION.SDK_INT < 30) list else Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component(context).flattenToString())
            runCatching { context.startActivity(own) }.onFailure { runCatching { context.startActivity(list) } }
        }

        fun command(context: Context) = "adb shell cmd appops set ${context.packageName} RECEIVE_SENSITIVE_NOTIFICATIONS allow"
    }
}
