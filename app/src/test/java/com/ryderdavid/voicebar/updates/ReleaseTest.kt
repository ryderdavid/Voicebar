package com.ryderdavid.voicebar.updates

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import com.ryderdavid.voicebar.Prefs
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class ReleaseTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private fun push(version: String) = mapOf("type" to "release", "version" to version, "note" to "Space is\nquick again.")

    @Test fun onlyANewerReleaseIsOffered() {
        assertEquals("Space is quick again.", assertNotNull(Release.offered(push("1.10.162"), "1.10.161")).note)
        assertNotNull(Release.offered(push("1.11.0"), "1.10.161"))
        assertNull(Release.offered(push("1.10.161"), "1.10.161"), "the same")
        assertNull(Release.offered(push("1.9.900"), "1.10.161"), "older, though its last number is bigger")
        assertNull(Release.offered(push("1.10.162") + ("type" to "other"), "1.10.161"))
    }

    @Test fun aStrangeVersionIsIgnored() {
        for (v in listOf("", "2", "1.2", "1.2.3.4", "../1.2.3", "1.2.3/../../x", "v1.2.3", "1.2.x")) assertNull(Release.of(v), v)
        assertNull(Release.of(null))
    }

    @Test fun theAddressIsVoicebarsOwn() = assertEquals(
        "https://github.com/ryderdavid/Voicebar/releases/download/v1.10.162/Voicebar-1.10.162.apk", Release.of("1.10.162")!!.address)

    @Test fun theNoticeAsks() {
        UpdateNotice.offer(context, Release("1.10.162", "Space is quick again."))
        val notice = shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications.single()
        assertEquals("Voicebar 1.10.162 is ready", shadowOf(notice).contentTitle)
        assertEquals(listOf("Update", "Later"), notice.actions.map { it.title.toString() })
    }

    /** Robolectric's phone has another keyboard chosen, as after an update that switched it. */
    @Test fun theWayBackShowsOnlyWhenSomethingWasTurnedOff() {
        val notices = shadowOf(context.getSystemService(NotificationManager::class.java))
        UpdateNotice.wayBack(context)
        assertEquals(0, notices.size(), "installed another way, or nothing was on")
        Prefs.get(context).edit { putInt(Prefs.BEFORE_UPDATE, 1) }
        UpdateNotice.wayBack(context)
        assertEquals(1, notices.size())
        assertFalse(Prefs.get(context).contains(Prefs.BEFORE_UPDATE), "asked once")
    }

    private fun pending() = Intent(Updater.STATUS).putExtra("version", "1.10.162")
        .putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_PENDING_USER_ACTION).putExtra(Intent.EXTRA_INTENT, Intent("test.CONFIRM"))

    /** The sheet was closed during the download: Android's question can't open, but isn't lost. */
    @Test fun aQuestionThatCantOpenWaitsAndCanBeAskedAgain() {
        val notices = shadowOf(context.getSystemService(NotificationManager::class.java))
        Updater.visible = false
        Updater.status(context, pending())
        assertTrue(Updater.state is Updater.State.Asking)
        assertEquals(1, notices.size(), "a notification leads back")
        assertNull(shadowOf(context as android.app.Application).nextStartedActivity)
        repeat(2) {
            Updater.confirm(context)
            assertEquals("test.CONFIRM", shadowOf(context as android.app.Application).nextStartedActivity.action)
        }
        assertEquals(0, notices.size())
        // "no" to Android: the offer is still there
        Updater.status(context, Intent(Updater.STATUS).putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE_ABORTED))
        assertEquals("1.10.162", (Updater.state as Updater.State.Ready).release.version)
    }

    @Test fun laterDoesntBlockTheNextUpdate() {
        Updater.visible = false
        Updater.status(context, pending())
        Updater.offer(Release("1.10.162"))
        assertTrue(Updater.state is Updater.State.Asking, "the same one: still Android's question")
        UpdateReceiver().onReceive(context, Intent(UpdateNotice.LATER))
        assertEquals("1.10.162", (Updater.state as Updater.State.Ready).release.version)
        Updater.status(context, pending())
        Updater.offer(Release("1.10.163"))
        assertEquals("1.10.163", (Updater.state as Updater.State.Ready).release.version, "a newer one takes its place")
    }

    @Test fun withTheSheetOpenTheQuestionComesAtOnce() {
        Updater.visible = true
        Updater.status(context, pending())
        assertEquals("test.CONFIRM", shadowOf(context as android.app.Application).nextStartedActivity.action)
        Updater.visible = false
    }

    @Test fun nobodyIsSignedUpUnasked() = assertFalse(Push.wanted(context))
    @Test fun aMessageThatComesAfterSwitchingItOffShowsNothing() {
        val notices = shadowOf(context.getSystemService(NotificationManager::class.java))
        val service = org.robolectric.Robolectric.buildService(PushService::class.java).create().get()
        val message = com.google.firebase.messaging.RemoteMessage.Builder("t").setData(push("99.0.0")).build()
        Prefs.get(context).edit { putBoolean(Prefs.UPDATE_NEWS, false) }
        service.onMessageReceived(message)
        assertEquals(0, notices.size())
        Prefs.get(context).edit { putBoolean(Prefs.UPDATE_NEWS, true) }
        service.onMessageReceived(message)
        assertEquals(1, notices.size())
    }

    @Test fun theSwitchCounts() { Prefs.get(context).edit { putBoolean(Prefs.UPDATE_NEWS, true) }; assertTrue(Push.wanted(context)) }
}
