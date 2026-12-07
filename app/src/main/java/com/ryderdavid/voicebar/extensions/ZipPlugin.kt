package com.ryderdavid.voicebar.extensions

import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

/**
 * Reads an extension zip: `plugin.json` and optionally `README.md`, at the root or in one folder (as
 * "Compress" on a Mac makes it, `__MACOSX` and all). Nothing else is read, nothing is extracted.
 */
object ZipPlugin {
    const val MAX_ZIP_BYTES = 1 shl 20
    private const val MAX_FILE_BYTES = 256 * 1024

    data class Contents(val manifest: String, val readme: String?)

    class Unreadable(message: String) : Exception(message)

    fun read(bytes: ByteArray): Contents {
        if (bytes.size > MAX_ZIP_BYTES) throw Unreadable("The zip is over 1 MB; an extension is just plugin.json and a README.")
        val files = HashMap<String, String>()
        runCatching {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    val path = e.name.replace('\\', '/').trimStart('/')
                    if (e.isDirectory || path.startsWith("__MACOSX/") || path.substringAfterLast('/').startsWith(".")) continue
                    val name = path.substringAfterLast('/')
                    if (name != "plugin.json" && name != "README.md") continue
                    if (path.count { it == '/' } > 1) continue
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    while (true) {
                        val n = zip.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        if (out.size() > MAX_FILE_BYTES) throw Unreadable("$path is too large")
                    }
                    val data = out.toByteArray()
                    if (files.put(name, data.toString(Charsets.UTF_8)) != null) throw Unreadable("The zip has more than one $name")
                }
            }
        }.onFailure { if (it is Unreadable) throw it; throw Unreadable("That file isn't a zip VoiceBar can read") }
        val manifest = files["plugin.json"] ?: throw Unreadable("No plugin.json in the zip (at its top level or in one folder)")
        return Contents(manifest, files["README.md"])
    }
}
