package com.ryderdavid.voicebar

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.ParcelFileDescriptor
import com.ryderdavid.voicebar.voice.Secrets
import org.json.JSONObject

/**
 * One Voicebar install hands its setup to another on the same phone: every setting, the dictionary,
 * the voice sample, the tuning versions, and (unlike a settings file) the API keys. It's for a
 * "Voicebar Dev" beside the real keyboard, so a trial build starts out set up like the real one.
 *
 * Only an app signed with the same key can ask: the provider sits behind a signature permission,
 * and checks the caller's signature again itself. Nothing is written to a file on the way; the
 * keys go from one app's memory to the other's over a pipe.
 */
class Handoff : ContentProvider() {
    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        val context = context ?: return null
        val pm = context.packageManager
        if (pm.checkSignatures(android.os.Process.myUid(), Binder.getCallingUid()) != PackageManager.SIGNATURE_MATCH)
            throw SecurityException("Only another Voicebar can ask for this.")
        val text = bundle(context).toByteArray()
        val pipe = ParcelFileDescriptor.createPipe()
        Thread {
            runCatching { ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { it.write(text) } }
        }.start()
        return pipe[0]
    }

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String = "application/json"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?) = 0

    data class Copied(val settings: Int, val words: Int, val voiceSample: Boolean, val keys: Int)

    companion object {
        const val FORMAT = "voicebar-handoff"
        /** The real keyboard's id: the one a trial build copies from. */
        const val MAIN = "com.ryderdavid.voicebar"
        val KEYS = listOf(Secrets.ELEVENLABS, Secrets.ANTHROPIC, Secrets.OPENAI, Secrets.OPENROUTER, Secrets.GEMINI) +
            com.ryderdavid.voicebar.voice.LiveSpeech.entries.map { it.keyName }

        /** This install's whole setup, keys included, as one text. Never written anywhere by this class. */
        fun bundle(context: Context): String {
            val keys = JSONObject()
            for (name in KEYS) Secrets.get(context, name)?.takeIf { it.isNotBlank() }?.let { keys.put(name, it) }
            return JSONObject().put("format", FORMAT).put("settings", JSONObject(Backup.export(context))).put("keys", keys).toString()
        }

        /** Takes in what [bundle] made: settings as a settings file would, then the keys. */
        fun take(context: Context, text: String): Copied {
            val root = runCatching { JSONObject(text) }.getOrNull()?.takeIf { it.optString("format") == FORMAT }
                ?: throw IllegalArgumentException("That isn't a Voicebar setup.")
            val s = Backup.import(context, root.getJSONObject("settings").toString())
            var keys = 0
            root.optJSONObject("keys")?.let { k ->
                for (name in KEYS) k.optString(name).takeIf { it.isNotBlank() }?.let { if (Secrets.put(context, name, it)) keys++ }
            }
            return Copied(s.settings, s.words, s.voiceSample, keys)
        }

        /** Whether this is a trial build with the real keyboard installed beside it, and able to hand over. */
        fun available(context: Context): Boolean = context.packageName != MAIN &&
            context.packageManager.resolveContentProvider("$MAIN.handoff", 0) != null

        /** Whether the real keyboard is there at all (it may be too old to hand over). */
        fun mainInstalled(context: Context): Boolean = context.packageName != MAIN &&
            runCatching { context.packageManager.getPackageInfo(MAIN, 0) }.isSuccess

        /** Copies the real keyboard's setup into this one. Throws with a plain message when it can't. */
        fun copyFromMain(context: Context): Copied {
            val text = context.contentResolver.openInputStream(Uri.parse("content://$MAIN.handoff/setup"))
                ?.use { it.readBytes().toString(Charsets.UTF_8) } ?: throw IllegalStateException("Voicebar didn't answer.")
            return take(context, text)
        }
    }
}
