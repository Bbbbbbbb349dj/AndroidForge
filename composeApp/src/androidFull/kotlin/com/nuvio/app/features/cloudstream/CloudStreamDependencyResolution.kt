package com.nuvio.app.features.cloudstream

import java.io.File

/** Native dependencies are registry identities, not a fuzzy search for the first
 * similar extension name. In ambiguous cases refuse to execute another package. */
internal object CloudStreamDependencyResolution {
    data class Candidate(
        val id: String,
        val name: String,
        val repository: String,
        val path: String,
        val packageUrl: String,
    )

    fun resolve(request: String, requesterRepository: String?, candidates: List<Candidate>): Candidate? {
        val value = request.trim().takeIf { it.isNotEmpty() && it.length <= 4096 } ?: return null
        val explicit = candidates.filter { it.id == value || it.path == value || it.packageUrl == value }
        if (explicit.isNotEmpty()) return explicit.singleOrNull()
        // A path or URL must match the installed file/package exactly; do not
        // interpret the basename of an arbitrary URL or path as a plugin request.
        if ('/' in value || '\\' in value || ':' in value || '#' in value) return null
        fun unique(matches: List<Candidate>): Candidate? {
            if (requesterRepository != null) {
                val local = matches.filter { it.repository == requesterRepository }
                if (local.isNotEmpty()) return local.singleOrNull()
            }
            return matches.singleOrNull()
        }
        val exactName = candidates.filter { it.name.equals(value, true) || File(it.path).name == value }
        if (exactName.isNotEmpty()) return unique(exactName)
        val aliases = candidates.filter {
            it.name.takeIf { name -> name.endsWith("Provider", true) }
                ?.dropLast("Provider".length)?.equals(value, true) == true
        }
        return unique(aliases)
    }
}
