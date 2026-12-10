package com.ryderdavid.voicebar.tuning

import android.content.Context
import com.ryderdavid.voicebar.AppLog
import java.io.File

/** Where this phone's tuning profiles are kept, and putting the one in use into effect at startup. */
object TuningBoot {
    fun store(context: Context) = TuningStore(File(context.applicationContext.filesDir, "tuning"))

    fun start(context: Context) {
        runCatching {
            val store = store(context)
            val kept = Tuning.apply(store.activeValues())
            AppLog.log("tuning", "profile ${store.activeId()}: ${kept.size} of ${Tuning.specs.size} settings changed from built-in")
        }.onFailure { AppLog.log("tuning", "couldn't load the tuning profile; built-in values in use", it) }
    }
}
