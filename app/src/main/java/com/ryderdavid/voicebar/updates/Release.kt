package com.ryderdavid.voicebar.updates

import com.ryderdavid.voicebar.report.Reports

/** A release of Voicebar: three numbers, and a sentence about what's better. Its address comes from here, never from a message. */
data class Release(val version: String, val note: String = "") {
    val parts: List<Int> = version.split('.').map { it.toInt() }
    val apk get() = "Voicebar-$version.apk"
    val address get() = "https://github.com/${Reports.REPO}/releases/download/v$version/$apk"

    fun newerThan(installed: String): Boolean {
        val other = of(installed)?.parts ?: return false
        for (i in 0..2) if (parts[i] != other[i]) return parts[i] > other[i]
        return false
    }

    companion object {
        private val VERSION = Regex("""\d{1,4}\.\d{1,4}\.\d{1,5}""")

        /** Null for anything but three numbers (a dev build's "-dev" is dropped). */
        fun of(version: String?, note: String? = null): Release? =
            version?.removeSuffix("-dev")?.takeIf { VERSION.matches(it) }?.let { Release(it, note.orEmpty().replace(Regex("\\s+"), " ").trim().take(300)) }

        /** What a push says, when it's a release newer than [installed]. */
        fun offered(data: Map<String, String>, installed: String): Release? =
            if (data["type"] != "release") null else of(data["version"], data["note"])?.takeIf { it.newerThan(installed) }
    }
}
