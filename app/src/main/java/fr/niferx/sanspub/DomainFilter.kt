package fr.niferx.sanspub

internal class DomainFilter(
    blocked: Set<String>,
    extraAllow: Set<String> = emptySet(),
) {
    private val blocked: Set<String> = blocked
    private val allow: Set<String> = Policy.allowSuffixes + extraAllow

    fun isBlocked(host: String): Boolean {
        val name = Domains.normalize(host) ?: return false
        if (isLocal(name) || suffixHit(name, allow)) return false
        return suffixHit(name, blocked)
    }

    private fun isLocal(name: String): Boolean {
        if (name == "localhost") return true
        return Policy.localSuffixes.any { name.endsWith(it) }
    }

    private fun suffixHit(name: String, set: Set<String>): Boolean {
        var current = name
        while (current.contains('.')) {
            if (current in set) return true
            current = current.substringAfter('.')
        }
        return false
    }
}
