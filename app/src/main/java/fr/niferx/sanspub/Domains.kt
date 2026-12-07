package fr.niferx.sanspub

import java.net.IDN

internal object Domains {
    private val label = Regex("^[a-z0-9_-]+$")

    fun normalize(raw: String): String? {
        var host = raw.trim().lowercase().trimEnd('.')
        if (host.isEmpty() || host.length > 253) return null
        if (host.any { it.isWhitespace() || it == '/' || it == ':' }) return null
        host = try {
            IDN.toASCII(host, IDN.ALLOW_UNASSIGNED).lowercase()
        } catch (_: IllegalArgumentException) {
            return null
        }
        val labels = host.split('.')
        if (labels.size < 2) return null
        if (labels.any { it.isEmpty() || it.length > 63 || !label.matches(it) }) return null
        if (labels.all { part -> part.all { it.isDigit() } }) return null
        return host
    }
}
