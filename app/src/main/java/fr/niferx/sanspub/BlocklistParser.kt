package fr.niferx.sanspub

internal object BlocklistParser {
    fun parseLine(line: String, rejectCritical: Boolean = true): String? {
        var text = line.trim()
        if (text.isEmpty() || text.startsWith("#") || text.startsWith("!")) return null
        val comment = text.indexOf('#')
        if (comment >= 0) text = text.substring(0, comment).trim()
        if (text.isEmpty()) return null
        val parts = text.split(Regex("\\s+"))
        val token = when {
            parts.size >= 2 && looksLikeAddress(parts[0]) -> parts[1]
            parts.size == 1 -> parts[0]
            else -> return null
        }
        val domain = Domains.normalize(token) ?: return null
        if (domain in Policy.publicSuffixes) return null
        if (rejectCritical && Policy.blocksCritical(domain)) return null
        return domain
    }

    private fun looksLikeAddress(token: String): Boolean {
        if (token.contains(':')) {
            return token.all { it.isDigit() || it == ':' || it in 'a'..'f' || it in 'A'..'F' }
        }
        val parts = token.split('.')
        if (parts.size != 4) return false
        return parts.all { part ->
            val value = part.toIntOrNull() ?: return false
            part.isNotEmpty() && value in 0..255
        }
    }
}
