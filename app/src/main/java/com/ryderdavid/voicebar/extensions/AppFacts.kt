package com.ryderdavid.voicebar.extensions

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri

/** What an extension's templates can know about the app being typed into ({app.*}). */
data class AppFacts(val id: String, val name: String, val links: List<String>, val browser: Boolean) {
    val guess get() = guessDomain(id)

    fun value(name: String): String? = when (name) {
        "app.id" -> id
        "app.name" -> this.name
        "app.links" -> links.joinToString(", ")
        "app.guess" -> guess
        else -> null
    }

    companion object {
        private val cache = HashMap<String, AppFacts>()
        private var browsers: Set<String>? = null
        private val TWO_PART = setOf("co", "com", "org", "net", "ac", "gov", "edu", "ne", "or")

        /** The app ID's first two parts reversed: com.dd.doordash → dd.com, md.obsidian → obsidian.md. */
        fun guessDomain(id: String): String? {
            val parts = id.split('.').filter { it.isNotEmpty() }
            return if (parts.size >= 2) "${parts[1]}.${parts[0]}".lowercase() else null
        }

        /** a.uber.com → uber.com; shop.example.co.uk → example.co.uk (a rough cut, no public-suffix list). */
        fun registrable(host: String): String? {
            val labels = host.lowercase().removePrefix("*.").trimEnd('.').split('.').filter { it.isNotEmpty() }
            if (labels.size < 2) return null
            val keep = if (labels.size >= 3 && labels.last().length == 2 && labels[labels.size - 2] in TWO_PART) 3 else 2
            return labels.takeLast(keep).joinToString(".")
        }

        /**
         * Registrable domains from hosts, those sharing a word with the app ID first (com.ubercab.eats:
         * uber.com before ubereats.com? both match "uber"; order of appearance breaks ties).
         */
        fun rankLinks(id: String, hosts: List<String>): List<String> {
            val words = id.lowercase().split('.').filter { it.length >= 3 && it !in setOf("com", "android", "app", "mobile", "client", "org", "net") }
            val domains = hosts.mapNotNull { registrable(it) }.distinct()
            fun matches(d: String) = d.substringBefore('.').let { label -> words.any { w -> w.contains(label) || label.contains(w) } }
            return (domains.filter(::matches) + domains.filterNot(::matches)).take(8)
        }

        /**
         * A website stands in for the app when the box is in a browser: its ID is the domain turned around
         * (theverge.com → com.theverge), so the answers asked and kept for it are the site's own.
         */
        fun site(host: String): AppFacts? {
            val domain = registrable(host) ?: return null
            return AppFacts(domain.split('.').reversed().joinToString("."), domain, listOf(domain), browser = false)
        }

        fun of(context: Context, id: String): AppFacts = synchronized(cache) { cache[id] } ?: load(context, id).also { synchronized(cache) { cache[id] = it } }

        private fun load(context: Context, id: String): AppFacts {
            val pm = context.packageManager
            val name = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(id, 0)).toString() }.getOrNull() ?: id
            val hosts = if (android.os.Build.VERSION.SDK_INT >= 31) runCatching {
                context.getSystemService(android.content.pm.verify.domain.DomainVerificationManager::class.java)
                    ?.getDomainVerificationUserState(id)?.hostToStateMap?.keys?.toList()
            }.getOrNull().orEmpty() else emptyList()
            return AppFacts(id, name, rankLinks(id, hosts), isBrowser(context, id))
        }

        /** Apps that open any web link (and installed web apps): their package says nothing about the site. */
        fun isBrowser(context: Context, id: String): Boolean {
            if (".webapk." in id || id.startsWith("org.chromium.webapk")) return true
            val set = browsers ?: runCatching {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.example.com/")).addCategory(Intent.CATEGORY_BROWSABLE)
                context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_ALL).map { it.activityInfo.packageName }.toSet()
            }.getOrDefault(emptySet()).also { browsers = it }
            return id in set
        }
    }
}
